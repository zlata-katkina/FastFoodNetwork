package ffn.inventory.adapter;
import ffn.inventory.core.*;
import ffn.shared.Database;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
public final class PostgresInventory implements InventoryPort {
    private final Database db;
    public PostgresInventory(Database db){this.db=db;}
    @Override public StockItem load(long productId){
        return db.one("SELECT i.*,p.name FROM stock_items i JOIN products p ON p.id=i.id WHERE i.id=?",r->new StockItem(r.getLong("id"),r.getString("name"),r.getBigDecimal("threshold"),r.getLong("version"),r.getBoolean("critical"),
            db.query("SELECT * FROM stock_batches WHERE product_id=? ORDER BY expiry,id",b->new StockItem.StockBatch(b.getLong("id"),b.getBigDecimal("quantity"),b.getObject("expiry",LocalDate.class),b.getBoolean("blocked")),productId)),productId);
    }
    @Override public List<StockItem> all(){return db.query("SELECT id FROM stock_items ORDER BY id",r->r.getLong(1)).stream().map(this::load).toList();}
    @Override public boolean receive(long line,long productId,BigDecimal quantity,LocalDate expiry){
        return db.execute("INSERT INTO stock_batches(product_id,source_line,quantity,expiry) VALUES(?,?,?,?) ON CONFLICT(source_line) DO NOTHING",productId,line,quantity,expiry)==1;
    }
    @Override public void quantity(long id,BigDecimal quantity){db.execute("UPDATE stock_batches SET quantity=? WHERE id=?",quantity,id);}
    @Override public void bump(long id){db.execute("UPDATE stock_items SET version=version+1 WHERE id=?",id);}
    @Override public void critical(long id,boolean value){db.execute("UPDATE stock_items SET critical=? WHERE id=?",value,id);}
    @Override public long saveCount(long id,long batch,BigDecimal expected,BigDecimal actual,long version){return db.id("INSERT INTO inventory_counts(product_id,batch_id,expected,actual,stock_version) VALUES(?,?,?,?,?) RETURNING id",id,batch,expected,actual,version);}
    private Count countRow(ResultSet r)throws SQLException{return new Count(r.getLong("id"),r.getLong("product_id"),r.getLong("batch_id"),r.getBigDecimal("expected"),r.getBigDecimal("actual"),r.getLong("stock_version"),r.getBoolean("applied"));}
    @Override public Count count(long id){return db.one("SELECT * FROM inventory_counts WHERE id=?",this::countRow,id);}
    @Override public List<Count> counts(){return db.query("SELECT * FROM inventory_counts ORDER BY id DESC",this::countRow);}
    @Override public void applyCount(long id){db.execute("UPDATE inventory_counts SET applied=true WHERE id=?",id);}
    @Override public void event(long id,String name,String details){db.event("Inventory",id,name,details);}
}
