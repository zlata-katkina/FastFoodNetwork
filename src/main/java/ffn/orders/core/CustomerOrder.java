package ffn.orders.core;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static ffn.shared.BusinessException.require;
public record CustomerOrder(long id,Status status,List<Item> items,Instant completedAt,BigDecimal completedTotal) {
    public enum Status{DRAFT,PLACED,COOKING,READY,COMPLETED,CANCELLED}
    public CustomerOrder{items=List.copyOf(items);}
    public record Item(long id,long menuId,String name,BigDecimal price,int quantity,boolean prepared){
        public BigDecimal subtotal(){return price.multiply(BigDecimal.valueOf(quantity));}
    }
    public BigDecimal total(){return completedTotal!=null?completedTotal:items.stream().map(Item::subtotal).reduce(BigDecimal.ZERO,BigDecimal::add);}
    public void editable(){require(status==Status.DRAFT,"Состав можно менять только в черновике");}
    public void place(){editable();require(!items.isEmpty(),"Нельзя передать пустой заказ на кухню");}
    public void start(){require(status==Status.PLACED,"Приготовление начинается только после передачи на кухню");}
    public Item item(long id){return items.stream().filter(x->x.id()==id).findFirst().orElseThrow(()->new ffn.shared.BusinessException("Позиция не найдена"));}
    public boolean markPrepared(long itemId){
        require(status==Status.COOKING,"Готовность отмечается только во время приготовления");
        item(itemId);return items.stream().allMatch(x->x.id()==itemId||x.prepared());
    }
    public void complete(){require(status==Status.READY,"Выдавать можно только полностью готовый заказ");}
    public void cancel(){require(status==Status.DRAFT||status==Status.PLACED,"После начала приготовления отмена запрещена");}
    public static void validQuantity(int q){require(q>0&&q<=999,"Количество должно быть от 1 до 999");}
}
