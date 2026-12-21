package ffn.shared;
import java.util.function.Supplier;
public interface UnitOfWork {
    <T> T transaction(Supplier<T> operation);
    default void run(Runnable operation) { transaction(() -> { operation.run(); return null; }); }
}
