package ffn.purchasing.persistence;
import ffn.shared.Database;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
public final class PurchaseDao {
    public record Supplier(long id,String name){}
    public record Line(long id,long productId,String product,BigDecimal quantity,LocalDate expiry){}
    public record SupplyOrder(long id,long supplierId,String supplier,String status,List<Line> lines,Delivery delivery){}
    public record Delivery(long id,String status,String note){}
    private final Database db;
    public PurchaseDao(Database db){this.db=db;}
    public List<Supplier> suppliers(){return db.query("SELECT * FROM suppliers ORDER BY id",r->new Supplier(r.getLong("id"),r.getString("name")));}
    public long create(long supplier){db.one("SELECT id FROM suppliers WHERE id=?",r->r.getLong(1),supplier);return db.id("INSERT INTO supply_orders(supplier_id,status) VALUES(?,'DRAFT') RETURNING id",supplier);}
    public SupplyOrder load(long id){return db.one("SELECT o.*,s.name FROM supply_orders o JOIN suppliers s ON s.id=o.supplier_id WHERE o.id=?",r->{
        var lines=db.query("SELECT l.*,p.name FROM supply_lines l JOIN products p ON p.id=l.product_id WHERE supply_id=? ORDER BY l.id",l->new Line(l.getLong("id"),l.getLong("product_id"),l.getString("name"),l.getBigDecimal("quantity"),l.getObject("expiry",LocalDate.class)),id);
        var ds=db.query("SELECT * FROM deliveries WHERE supply_id=?",d->new Delivery(d.getLong("id"),d.getString("status"),d.getString("check_note")),id);
        return new SupplyOrder(id,r.getLong("supplier_id"),r.getString("name"),r.getString("status"),lines,ds.isEmpty()?null:ds.getFirst());
    },id);}
    public List<SupplyOrder> all(){return db.query("SELECT id FROM supply_orders ORDER BY id DESC",r->r.getLong(1)).stream().map(this::load).toList();}
    public void add(long id,long product,BigDecimal qty,LocalDate expiry){db.one("SELECT id FROM products WHERE id=?",r->r.getLong(1),product);db.execute("INSERT INTO supply_lines(supply_id,product_id,quantity,expiry) VALUES(?,?,?,?)",id,product,qty,expiry);}
    public void change(long id,BigDecimal qty,LocalDate expiry){db.execute("UPDATE supply_lines SET quantity=?,expiry=? WHERE id=?",qty,expiry,id);}
    public void remove(long id){db.execute("DELETE FROM supply_lines WHERE id=?",id);}
    public void status(long id,String status){db.execute("UPDATE supply_orders SET status=? WHERE id=?",status,id);}
    public long schedule(long id){return db.id("INSERT INTO deliveries(supply_id,status) VALUES(?,'EXPECTED') RETURNING id",id);}
    public void delivery(long id,String status){db.execute("UPDATE deliveries SET status=? WHERE id=?",status,id);}
    public void inspected(long id,String status,String note){db.execute("UPDATE deliveries SET status=?,check_note=? WHERE id=?",status,note,id);}
    public void event(long id,String name,String details){db.event("Purchasing",id,name,details);}
}
