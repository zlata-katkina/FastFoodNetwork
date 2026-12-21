package ffn;
import ffn.shared.*;
import ffn.inventory.core.InventoryService;
import ffn.inventory.adapter.PostgresInventory;
import ffn.orders.core.OrderCommandHandler;
import ffn.orders.adapter.PostgresOrders;
import ffn.purchasing.service.PurchaseService;
import ffn.purchasing.persistence.PurchaseDao;
import ffn.analytics.*;
import ffn.web.*;
import java.util.concurrent.*;
public final class Main {
    public static void main(String[] args)throws Exception{
        Database db=Database.fromEnv();var clock=RestaurantClock.system();
        var stock=new InventoryService(new PostgresInventory(db),db,clock);
        var order=new OrderCommandHandler(new PostgresOrders(db),db,clock);
        var purchase=new PurchaseService(new PurchaseDao(db),db,stock,product->stock.list().stream().anyMatch(x->x.id()==product&&x.available(stock.today()).compareTo(x.threshold())<=0),clock);
        var clickhouse=ClickHouseAdapter.fromEnv();
        var outbox=new OutboxStore(db);var projector=new OutboxProjector(outbox,clickhouse);
        var report=new CompletedOrdersQuery(clickhouse,RestaurantClock.ZONE);
        var worker=Executors.newScheduledThreadPool(2);
        worker.scheduleWithFixedDelay(()->safely(projector::tick),0,5,TimeUnit.SECONDS);
        worker.scheduleWithFixedDelay(()->safely(stock::refreshAllCritical),0,5,TimeUnit.SECONDS);
        new WebServer(purchase,stock,order,report,outbox,projector,new HistoryReader(db)).start(Integer.parseInt(Database.env("PORT","8080")));
        System.out.println("FastFood Network: http://localhost:"+Database.env("PORT","8080"));
    }
    private static void safely(Runnable action){try{action.run();}catch(RuntimeException e){e.printStackTrace();}}
}
