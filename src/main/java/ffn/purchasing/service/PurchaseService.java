package ffn.purchasing.service;
import ffn.purchasing.persistence.PurchaseDao;
import ffn.inventory.core.ReceiveStock;
import ffn.shared.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.function.LongPredicate;
import static ffn.shared.BusinessException.require;
import static ffn.purchasing.service.PurchaseRules.*;
public final class PurchaseService {
    private final PurchaseDao dao;
    private final UnitOfWork tx;
    private final ReceiveStock inventory;
    private final LongPredicate shortage;
    private final Clock clock;
    public PurchaseService(PurchaseDao dao,UnitOfWork tx,ReceiveStock inventory,LongPredicate shortage,Clock clock){
        this.dao=dao;this.tx=tx;this.inventory=inventory;this.shortage=shortage;this.clock=clock;
    }
    public List<PurchaseDao.Supplier> suppliers(){return tx.transaction(dao::suppliers);}
    public List<PurchaseDao.SupplyOrder> list(){return tx.transaction(dao::all);}
    public long createSupplyOrder(long supplier){return tx.transaction(()->{long id=dao.create(supplier);dao.event(id,"SupplyOrderCreated","");return id;});}
    public long createFromShortage(long supplier,long product,BigDecimal qty,LocalDate expiry){
        validateLine(qty,expiry);
        return tx.transaction(()->{
            require(shortage.test(product),"Критический запас уже восстановлен");
            long id=createSupplyOrder(supplier);dao.add(id,product,qty,expiry);dao.event(id,"ManagerSupplyDecision","Менеджер создал черновик по дефициту продукта #"+product);return id;
        });
    }
    private void validateLine(BigDecimal qty,LocalDate expiry){
        require(qty!=null&&qty.signum()>0&&qty.scale()<=3&&qty.compareTo(new BigDecimal("99999999999"))<=0,"Количество должно быть положительным, до трёх знаков после запятой");
        require(expiry!=null,"Укажите срок годности");
    }
    public void addLine(long id,long product,BigDecimal qty,LocalDate expiry){validateLine(qty,expiry);tx.run(()->{state(dao.load(id).status(),"DRAFT");dao.add(id,product,qty,expiry);});}
    public void changeLine(long id,long line,BigDecimal qty,LocalDate expiry){validateLine(qty,expiry);tx.run(()->{var order=dao.load(id);state(order.status(),"DRAFT");require(order.lines().stream().anyMatch(x->x.id()==line),"Строка не принадлежит заказу");dao.change(line,qty,expiry);});}
    public void removeLine(long id,long line){tx.run(()->{var order=dao.load(id);state(order.status(),"DRAFT");require(order.lines().stream().anyMatch(x->x.id()==line),"Строка не принадлежит заказу");dao.remove(line);});}
    public void sendSupplyOrder(long id){tx.run(()->{
        var order=dao.load(id);send(order.status(),order.lines().isEmpty());dao.status(id,"SENT");dao.event(id,"SupplyOrderSent","");
        long delivery=dao.schedule(id);dao.event(id,"DeliveryExpected","Поставка #"+delivery);
    });}
    public void registerSupplierResponse(long id,boolean yes){tx.run(()->{
        var order=dao.load(id);state(order.status(),"SENT");state(delivery(order).status(),"EXPECTED");
        dao.status(id,yes?"CONFIRMED":"REJECTED");dao.event(id,yes?"SupplyOrderConfirmed":"SupplyOrderRejected","");
        if(!yes){dao.delivery(order.delivery().id(),"CANCELLED");dao.event(id,"DeliveryCancelled","Отказ поставщика");}
    });}
    private PurchaseDao.Delivery delivery(PurchaseDao.SupplyOrder order){
        require(order.delivery()!=null,"Поставка ещё не ожидается");return order.delivery();
    }
    private void transition(long id,String expected,String next,String event){tx.run(()->{
        var order=dao.load(id);var d=delivery(order);state(d.status(),expected);dao.delivery(d.id(),next);dao.event(id,event,"Поставка #"+d.id());
    });}
    public void registerDeliveryDispatch(long id){tx.run(()->{state(dao.load(id).status(),"CONFIRMED");transition(id,"EXPECTED","DISPATCHED","DeliveryDispatched");});}
    public void registerDeliveryArrival(long id){transition(id,"DISPATCHED","ARRIVED","DeliveryArrived");}
    public void checkProducts(long id,boolean pass,String note){tx.run(()->{
        var o=dao.load(id);var d=delivery(o);state(d.status(),"ARRIVED");
        boolean valid=o.lines().stream().noneMatch(l->l.expiry().isBefore(LocalDate.now(clock)));
        require(!pass||valid,"В поставке есть просроченные продукты, требуется отрицательная проверка");
        dao.inspected(d.id(),pass?"CHECK_PASSED":"CHECK_FAILED",note==null?"":note);
        dao.event(id,"ProductsChecked",pass?"Проверка пройдена: "+note:"Проверка не пройдена: "+note);
    });}
    public void acceptProducts(long id){tx.run(()->{
        var o=dao.load(id);var d=delivery(o);if(d.status().equals("ACCEPTED"))return;
        acceptance(d.status());
        require(o.lines().stream().noneMatch(l->l.expiry().isBefore(LocalDate.now(clock))),"Срок годности истёк после проверки");
        dao.delivery(d.id(),"ACCEPTED");dao.event(id,"ProductsAccepted","Поставка #"+d.id());
        for(var l:o.lines())inventory.receiveStock(l.id(),l.productId(),l.quantity(),l.expiry());
    });}
    public void rejectProducts(long id){tx.run(()->{
        var o=dao.load(id);var d=delivery(o);
        require(d.status().equals("CHECK_FAILED") || (d.status().equals("CHECK_PASSED")&&o.lines().stream().anyMatch(l->l.expiry().isBefore(LocalDate.now(clock)))),"Отклонение возможно после отрицательной проверки либо истечения срока после проверки");
        dao.delivery(d.id(),"REJECTED");dao.event(id,"ProductsRejected","Поставка #"+d.id());
    });}
    public void requestReturn(long id){transition(id,"REJECTED","RETURN_REQUESTED","ReturnRequested");}
    public void confirmReturn(long id){transition(id,"RETURN_REQUESTED","RETURNED","ProductsReturned");}
}
