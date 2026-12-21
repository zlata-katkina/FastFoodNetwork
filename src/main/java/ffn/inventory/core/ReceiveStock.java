package ffn.inventory.core;
import java.math.BigDecimal;
import java.time.LocalDate;
@FunctionalInterface
public interface ReceiveStock {
    void receiveStock(long sourceLine,long productId,BigDecimal quantity,LocalDate expiry);
}
