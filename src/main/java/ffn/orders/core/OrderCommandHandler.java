package ffn.orders.core;
import ffn.shared.UnitOfWork;
import java.time.Clock;
import java.util.List;
import static ffn.orders.core.CustomerOrder.Status.*;
public final class OrderCommandHandler {
    private final OrderPort store;
    private final UnitOfWork tx;
    private final Clock clock;
    public OrderCommandHandler(OrderPort store,UnitOfWork tx,Clock clock){this.store=store;this.tx=tx;this.clock=clock;}
    public long createOrderDraft(){return tx.transaction(()->{long id=store.create();store.event(id,"OrderDraftCreated","");return id;});}
    public List<CustomerOrder> orders(){return tx.transaction(store::all);}
    public List<OrderPort.MenuItem> menu(){return tx.transaction(store::menu);}
    public void addOrderItem(long id,long menuId,int qty){CustomerOrder.validQuantity(qty);tx.run(()->{store.load(id).editable();store.add(id,store.menu(menuId),qty);store.event(id,"OrderItemAdded","Меню #"+menuId+", "+qty+" шт.");});}
    public void changeOrderItem(long id,long itemId,int qty){CustomerOrder.validQuantity(qty);tx.run(()->{var order=store.load(id);order.editable();order.item(itemId);store.change(itemId,qty);store.event(id,"OrderItemChanged","Позиция #"+itemId+", "+qty+" шт.");});}
    public void removeOrderItem(long id,long itemId){tx.run(()->{var order=store.load(id);order.editable();order.item(itemId);store.remove(itemId);store.event(id,"OrderItemRemoved","Позиция #"+itemId);});}
    public void placeCustomerOrder(long id){tx.run(()->{store.load(id).place();store.state(id,PLACED);store.event(id,"CustomerOrderPlaced","");});}
    public void startCooking(long id){tx.run(()->{store.load(id).start();store.state(id,COOKING);store.event(id,"CookingStarted","");});}
    public void markDishPrepared(long id,long itemId){tx.run(()->{
        var order=store.load(id);
        if(order.status()==READY&&order.item(itemId).prepared())return;
        boolean ready=order.markPrepared(itemId);
        if(!order.item(itemId).prepared()){store.prepared(itemId);store.event(id,"DishPrepared","Позиция #"+itemId);}
        if(ready){store.state(id,READY);store.event(id,"CustomerOrderReady","");}
    });}
    public void completeCustomerOrder(long id){tx.run(()->{
        var order=store.load(id); if(order.status()==COMPLETED)return;
        order.complete();var fact=new OrderPort.Completed(id,clock.instant(),order.total());
        store.completed(fact);store.event(id,"CustomerOrderCompleted",fact.amount().toPlainString()+" руб.");
    });}
    public void cancelCustomerOrder(long id){tx.run(()->{var order=store.load(id);if(order.status()==CANCELLED)return;order.cancel();store.state(id,CANCELLED);store.event(id,"CustomerOrderCancelled","");});}
}
