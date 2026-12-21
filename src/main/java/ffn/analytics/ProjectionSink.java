package ffn.analytics;
import ffn.orders.core.OrderPort.Completed;
@FunctionalInterface
public interface ProjectionSink {void append(Completed event);}
