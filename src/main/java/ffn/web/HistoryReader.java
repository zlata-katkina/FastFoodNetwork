package ffn.web;
import ffn.shared.Database;
import java.time.OffsetDateTime;
import java.util.List;
public final class HistoryReader {
    public record Event(long id,String context,long aggregateId,String name,String details,OffsetDateTime time){}
    private final Database db;
    public HistoryReader(Database db){this.db=db;}
    public List<Event> list(){return db.transaction(()->db.query("SELECT * FROM business_events ORDER BY id DESC LIMIT 200",r->new Event(r.getLong("id"),r.getString("context"),r.getLong("aggregate_id"),r.getString("event_name"),r.getString("details"),r.getObject("at",OffsetDateTime.class))));}
}
