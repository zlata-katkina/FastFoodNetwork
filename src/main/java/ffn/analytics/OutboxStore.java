package ffn.analytics;
import ffn.orders.core.OrderPort.Completed;
import ffn.shared.Database;
import java.time.OffsetDateTime;
import java.util.List;
public final class OutboxStore implements ProjectionQueue {
    private final Database db;
    public OutboxStore(Database db){this.db=db;}
    public record Status(long pending,long delivered,long errors){}
    public List<Completed> pending(){
        return db.transaction(()->db.query("SELECT * FROM completed_order_outbox WHERE processed_at IS NULL ORDER BY order_id LIMIT 100",r->new Completed(r.getLong("order_id"),r.getObject("completed_at",OffsetDateTime.class).toInstant(),r.getBigDecimal("total"))));
    }
    public void success(long id){db.run(()->db.execute("UPDATE completed_order_outbox SET processed_at=now(),attempts=attempts+1,last_error=NULL WHERE order_id=?",id));}
    public void failure(long id,String error){db.run(()->db.execute("UPDATE completed_order_outbox SET attempts=attempts+1,last_error=? WHERE order_id=? AND processed_at IS NULL",error,id));}
    public Status status(){return db.transaction(()->db.one("SELECT count(*) FILTER(WHERE processed_at IS NULL),count(*) FILTER(WHERE processed_at IS NOT NULL),count(*) FILTER(WHERE last_error IS NOT NULL) FROM completed_order_outbox",r->new Status(r.getLong(1),r.getLong(2),r.getLong(3))));}
    public void replay(){db.run(()->db.execute("UPDATE completed_order_outbox SET processed_at=NULL,last_error=NULL WHERE processed_at IS NOT NULL"));}
}
