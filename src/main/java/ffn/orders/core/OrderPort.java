package ffn.orders.core;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
public interface OrderPort {
    record MenuItem(long id,String name,BigDecimal price){}
    record Completed(long orderId,Instant completedAt,BigDecimal amount){}
    long create();
    CustomerOrder load(long id);
    List<CustomerOrder> all();
    List<MenuItem> menu();
    MenuItem menu(long id);
    void add(long orderId,MenuItem item,int quantity);
    void change(long itemId,int quantity);
    void remove(long itemId);
    void prepared(long itemId);
    void state(long id,CustomerOrder.Status status);
    void completed(Completed fact);
    void event(long id,String name,String detail);
}
