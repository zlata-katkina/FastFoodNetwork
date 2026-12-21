package ffn.analytics;
import ffn.orders.core.OrderPort.Completed;
import java.util.List;
public interface ProjectionQueue {
    List<Completed> pending();
    void success(long id);
    void failure(long id,String error);
    void replay();
}
