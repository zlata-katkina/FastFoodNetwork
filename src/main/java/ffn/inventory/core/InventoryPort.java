package ffn.inventory.core;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
public interface InventoryPort {
    record Count(long id,long productId,long batchId,BigDecimal expected,BigDecimal actual,long version,boolean applied){}
    StockItem load(long productId);
    List<StockItem> all();
    boolean receive(long sourceLine,long productId,BigDecimal quantity,LocalDate expiry);
    void quantity(long batchId,BigDecimal quantity);
    void bump(long productId);
    void critical(long productId,boolean value);
    long saveCount(long productId,long batchId,BigDecimal expected,BigDecimal actual,long version);
    Count count(long id);
    List<Count> counts();
    void applyCount(long id);
    void event(long productId,String name,String details);
}
