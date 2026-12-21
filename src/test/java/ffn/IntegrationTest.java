package ffn;
import ffn.shared.*;
import ffn.inventory.core.*;
import ffn.inventory.adapter.PostgresInventory;
import ffn.orders.core.*;
import ffn.orders.adapter.PostgresOrders;
import ffn.purchasing.service.PurchaseService;
import ffn.purchasing.persistence.PurchaseDao;
import ffn.analytics.*;
import java.time.*;
import java.math.BigDecimal;
import static ffn.UnitTest.*;
public final class IntegrationTest {
    public static void main(String[] args){
        var db=Database.fromEnv();var clock=RestaurantClock.system();
        var stock=new InventoryService(new PostgresInventory(db),db,clock);
        var orderAdapter=new PostgresOrders(db);
        var orders=new OrderCommandHandler(orderAdapter,db,clock);
        var dao=new PurchaseDao(db);
        var purchase=new PurchaseService(dao,db,stock,p->stock.list().stream().anyMatch(x->x.id()==p&&x.available(stock.today()).compareTo(x.threshold())<=0),clock);
        var today=stock.today();var click=ClickHouseAdapter.fromEnv();var outbox=new OutboxStore(db);var projector=new OutboxProjector(outbox,click);
        var report=new CompletedOrdersQuery(click,RestaurantClock.ZONE);
        test("PostgreSQL: FEFO and stale count",()->{
            var initial=stock.list().getFirst();eq(initial.available(today),"7");
            long count=stock.takeInventory(1,initial.batches().getFirst().id(),b("2"));
            stock.consumeStock(1,b("5"));var res=stock.list().getFirst();eq(res.available(today),"2");eq(res.batches().getFirst().quantity(),"0");eq(res.batches().getLast().quantity(),"2");fails(()->stock.consumeStock(1,b("3")));fails(()->stock.adjustInventory(count));
            yes(res.critical(),"critical flag");
        });
        test("Purchasing/Inventory: manager decision, accepted delivery, replay",()->{
            long id=purchase.createFromShortage(1,1,b("3"),today.plusDays(5));purchase.sendSupplyOrder(id);purchase.registerSupplierResponse(id,true);
            purchase.registerDeliveryDispatch(id);purchase.registerDeliveryArrival(id);fails(()->purchase.acceptProducts(id));purchase.checkProducts(id,true,"ok");purchase.acceptProducts(id);purchase.acceptProducts(id);
            eq(stock.list().getFirst().available(today),"5");
            long batches=db.transaction(()->db.id("SELECT count(*) FROM stock_batches WHERE source_line IN (SELECT id FROM supply_lines WHERE supply_id=?)",id));yes(batches==1,"one receipt");
            long line=db.transaction(()->dao.load(id).lines().getFirst().id());
            stock.receiveStock(line,1,b("3"),today.plusDays(5));eq(stock.list().getFirst().available(today),"5");
        });
        test("Purchasing: supplier refusal, negative check, returned delivery not received",()->{
            long refused=purchase.createSupplyOrder(1);purchase.addLine(refused,2,b("1"),today.plusDays(2));purchase.sendSupplyOrder(refused);purchase.registerSupplierResponse(refused,false);fails(()->purchase.registerDeliveryDispatch(refused));
            yes(db.transaction(()->dao.load(refused).delivery().status()).equals("CANCELLED"),"expected cancelled");
            BigDecimal before=stock.list().get(1).available(today);
            long id=purchase.createSupplyOrder(1);purchase.addLine(id,2,b("2"),today.plusDays(4));purchase.sendSupplyOrder(id);purchase.registerSupplierResponse(id,true);purchase.registerDeliveryDispatch(id);purchase.registerDeliveryArrival(id);purchase.checkProducts(id,false,"defect");fails(()->purchase.acceptProducts(id));purchase.rejectProducts(id);purchase.requestReturn(id);purchase.confirmReturn(id);
            yes(stock.list().get(1).available(today).compareTo(before)==0,"rejected delivery did not change stock");
        });
        test("Atomic receipt rollback if Inventory fails after saving",()->{
            BigDecimal before=stock.list().getFirst().available(today);
            var broken=new PurchaseService(dao,db,(line,prod,qty,expiry)->{stock.receiveStock(line,prod,qty,expiry);throw new IllegalStateException("simulated failure");},p->true,clock);
            long id=broken.createSupplyOrder(1);broken.addLine(id,1,b("1"),today.plusDays(2));broken.sendSupplyOrder(id);broken.registerSupplierResponse(id,true);broken.registerDeliveryDispatch(id);broken.registerDeliveryArrival(id);broken.checkProducts(id,true,"ok");
            try{broken.acceptProducts(id);throw new AssertionError("expected failure");}catch(IllegalStateException expected){}
            yes(db.transaction(()->dao.load(id).delivery().status()).equals("CHECK_PASSED"),"delivery rolled back");
            yes(stock.list().getFirst().available(today).compareTo(before)==0,"stock rolled back");
        });
        test("Orders/CQRS/outbox: cancel excludes, issue persists, failure/recovery and duplicate delivery",()->{
            projector.tick();var before=report.handle(today,today);
            long cancelled=orders.createOrderDraft();orders.addOrderItem(cancelled,1,1);orders.placeCustomerOrder(cancelled);orders.cancelCustomerOrder(cancelled);
            long id=orders.createOrderDraft();orders.addOrderItem(id,1,1);orders.addOrderItem(id,2,1);
            orders.placeCustomerOrder(id);orders.startCooking(id);fails(()->orders.cancelCustomerOrder(id));var o=db.transaction(()->orderAdapter.load(id));
            orders.markDishPrepared(id,o.items().getFirst().id());fails(()->orders.completeCustomerOrder(id));orders.markDishPrepared(id,o.items().getLast().id());orders.completeCustomerOrder(id);orders.completeCustomerOrder(id);
            yes(db.transaction(()->orderAdapter.load(id).status())==CustomerOrder.Status.COMPLETED,"operational status committed");
            yes(outbox.status().pending()==1,"pending completion");
            var unavailable=new ClickHouseAdapter("http://127.0.0.1:1/","fastfood","fastfood_demo");
            new OutboxProjector(outbox,unavailable).tick();
            yes(outbox.status().pending()==1&&outbox.status().errors()==1,"failure retained");
            yes(report.handle(today,today).count()==before.count(),"not updated prematurely");
            projector.tick();var after=report.handle(today,today);
            yes(after.count()==before.count()+1&&after.total().compareTo(before.total().add(b("510")))==0,"updated report");
            projector.replay();projector.tick();var again=report.handle(today,today);
            yes(again.count()==after.count()&&again.total().compareTo(after.total())==0,"replay deduplicated");
            yes(outbox.status().pending()==0&&outbox.status().errors()==0,"queue recovered");
            long cancelledFacts=db.transaction(()->db.id("SELECT count(*) FROM completed_order_outbox WHERE order_id=?",cancelled));yes(cancelledFacts==0,"cancel does not enter report");
        });
        System.out.println("INTEGRATION TESTS PASSED: 5");
    }
}
