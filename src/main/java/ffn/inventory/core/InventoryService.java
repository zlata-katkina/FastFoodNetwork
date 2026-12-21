package ffn.inventory.core;
import ffn.shared.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static ffn.shared.BusinessException.require;
public final class InventoryService implements ReceiveStock {
    private final InventoryPort store;
    private final UnitOfWork tx;
    private final Clock clock;
    public InventoryService(InventoryPort store,UnitOfWork tx,Clock clock){this.store=store;this.tx=tx;this.clock=clock;}
    public LocalDate today(){return LocalDate.now(clock);}
    public List<StockItem> list(){return tx.transaction(store::all);}
    public List<InventoryPort.Count> counts(){return tx.transaction(store::counts);}
    @Override public void receiveStock(long sourceLine,long productId,BigDecimal quantity,LocalDate expiry){
        StockItem.positive(quantity);
        require(expiry!=null,"Укажите срок годности");
        tx.run(()->{
            store.load(productId);
            if(store.receive(sourceLine,productId,quantity,expiry)){
                store.bump(productId);
                store.event(productId,"StockReceived","Строка поставки "+sourceLine+": "+quantity+" кг");
                refreshCritical(productId);
            }
        });
    }
    public void consumeStock(long productId,BigDecimal quantity){
        tx.run(()->{
            var plan=store.load(productId).consume(quantity,today());
            for(var d:plan)store.quantity(d.batchId(),d.remaining());
            store.bump(productId);
            store.event(productId,"StockConsumed",quantity+" кг, FEFO");
            refreshCritical(productId);
        });
    }
    public void writeOffExpiredProducts(long productId){
        tx.run(()->{
            var item=store.load(productId);BigDecimal removed=BigDecimal.ZERO;
            for(var b:item.batches())if(b.expiry().isBefore(today())&&b.quantity().signum()>0){
                removed=removed.add(b.quantity());store.quantity(b.id(),BigDecimal.ZERO);
            }
            if(removed.signum()>0){store.bump(productId);store.event(productId,"ProductsWrittenOff",removed+" кг");}
            refreshCritical(productId);
        });
    }
    public long takeInventory(long productId,long batchId,BigDecimal actual){
        require(actual!=null&&actual.signum()>=0&&actual.scale()<=3&&actual.compareTo(new BigDecimal("99999999999"))<=0,"Фактический остаток должен быть неотрицательным");
        return tx.transaction(()->{
            var item=store.load(productId);var b=item.batch(batchId);
            long id=store.saveCount(productId,batchId,b.quantity(),actual,item.version());
            store.event(productId,"InventoryTaken","Подсчёт #"+id+", партия #"+batchId);return id;
        });
    }
    public void adjustInventory(long id){
        tx.run(()->{
            var count=store.count(id);
            if(count.applied())return;
            var item=store.load(count.productId());
            require(item.version()==count.version(),"Запас изменился после подсчёта. Выполните новый подсчёт");
            item.batch(count.batchId());
            store.quantity(count.batchId(),count.actual()); store.bump(item.id());store.applyCount(id);
            store.event(item.id(),"InventoryAdjusted","Подсчёт #"+id+": "+count.expected()+" → "+count.actual());
            refreshCritical(item.id());
        });
    }
    public void refreshAllCritical(){tx.run(()->store.all().forEach(x->refreshCritical(x.id())));}
    private void refreshCritical(long id){
        var item=store.load(id);var available=item.available(today());boolean critical=available.compareTo(item.threshold())<=0;
        if(critical!=item.critical()){
            store.critical(id,critical);
            if(critical)store.event(id,"CriticalStockLevelReached","Доступно "+available+" кг, порог "+item.threshold()+" кг");
        }
    }
}
