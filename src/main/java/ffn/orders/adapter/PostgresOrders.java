package ffn.orders.adapter;
import ffn.orders.core.*;
import ffn.shared.Database;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
public final class PostgresOrders implements OrderPort {
    private final Database db;
    public PostgresOrders(Database db){this.db=db;}
    @Override public long create(){return db.id("INSERT INTO customer_orders(status) VALUES('DRAFT') RETURNING id");}
    @Override public CustomerOrder load(long id){return db.one("SELECT * FROM customer_orders WHERE id=?",r->{
        var completed=r.getObject("completed_at",OffsetDateTime.class);
        return new CustomerOrder(id,CustomerOrder.Status.valueOf(r.getString("status")),
            db.query("SELECT * FROM order_items WHERE order_id=? ORDER BY id",i->new CustomerOrder.Item(i.getLong("id"),i.getLong("menu_id"),i.getString("name"),i.getBigDecimal("price"),i.getInt("quantity"),i.getBoolean("prepared")),id),
            completed==null?null:completed.toInstant(),r.getBigDecimal("total"));
    },id);}
    @Override public List<CustomerOrder> all(){return db.query("SELECT id FROM customer_orders ORDER BY id DESC",r->r.getLong(1)).stream().map(this::load).toList();}
    @Override public List<MenuItem> menu(){return db.query("SELECT * FROM menu_items ORDER BY id",r->new MenuItem(r.getLong("id"),r.getString("name"),r.getBigDecimal("price")));}
    @Override public MenuItem menu(long id){return db.one("SELECT * FROM menu_items WHERE id=?",r->new MenuItem(id,r.getString("name"),r.getBigDecimal("price")),id);}
    @Override public void add(long id,MenuItem i,int qty){db.execute("INSERT INTO order_items(order_id,menu_id,name,price,quantity) VALUES(?,?,?,?,?)",id,i.id(),i.name(),i.price(),qty);}
    @Override public void change(long id,int qty){db.execute("UPDATE order_items SET quantity=? WHERE id=?",qty,id);}
    @Override public void remove(long id){db.execute("DELETE FROM order_items WHERE id=?",id);}
    @Override public void prepared(long id){db.execute("UPDATE order_items SET prepared=true WHERE id=?",id);}
    @Override public void state(long id,CustomerOrder.Status status){
        db.execute("UPDATE customer_orders SET status=?,total=CASE WHEN ?='PLACED' THEN (SELECT sum(price*quantity) FROM order_items WHERE order_id=?) ELSE total END WHERE id=?",status.name(),status.name(),id,id);
    }
    @Override public void completed(Completed f){
        var time=f.completedAt().atOffset(ZoneOffset.UTC);
        db.execute("UPDATE customer_orders SET status='COMPLETED',completed_at=?,total=? WHERE id=?",time,f.amount(),f.orderId());
        db.execute("INSERT INTO completed_order_outbox(order_id,completed_at,total) VALUES(?,?,?)",f.orderId(),time,f.amount());
    }
    @Override public void event(long id,String name,String detail){db.event("Orders",id,name,detail);}
}
