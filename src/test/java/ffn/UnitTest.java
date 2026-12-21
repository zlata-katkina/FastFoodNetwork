package ffn;
import ffn.shared.*;
import ffn.inventory.core.*;
import ffn.orders.core.*;
import ffn.analytics.CompletedOrdersQuery;
import ffn.purchasing.service.PurchaseRules;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import java.nio.file.*;
public final class UnitTest {
    private static int passed=0;
    private static final Clock CLOCK=Clock.fixed(Instant.parse("2026-12-19T12:00:00Z"),RestaurantClock.ZONE);
    private static final LocalDate TODAY=LocalDate.now(CLOCK);
    private static final UnitOfWork TX=new UnitOfWork(){public <T>T transaction(Supplier<T> operation){return operation.get();}};
    static BigDecimal b(String s){return new BigDecimal(s);}
    static void yes(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    static void eq(BigDecimal value,String expected){yes(value.compareTo(b(expected))==0,"Expected "+expected+", actual "+value);}
    static void fails(Runnable fn){try{fn.run();throw new AssertionError("Expected business rejection");}catch(BusinessException expected){}}
    static void test(String name,Runnable fn){fn.run();passed++;System.out.println("PASS "+name);}
    public static void main(String[] args)throws Exception{
        test("Purchasing: empty draft and wrong state rejected",()->{fails(()->PurchaseRules.send("DRAFT",true));fails(()->PurchaseRules.send("SENT",false));PurchaseRules.send("DRAFT",false);});
        test("Purchasing: acceptance requires positive check",()->{fails(()->PurchaseRules.acceptance("ARRIVED"));fails(()->PurchaseRules.acceptance("CHECK_FAILED"));PurchaseRules.acceptance("CHECK_PASSED");});
        test("Inventory: FEFO, expiry inclusive, blocked/expired excluded",()->{
            var fake=new StockFake();var s=new InventoryService(fake,TX,CLOCK);
            eq(s.list().getFirst().available(TODAY),"7");
            s.consumeStock(1,b("5"));eq(fake.batches.get(1L).quantity(),"0");eq(fake.batches.get(2L).quantity(),"2");
            eq(fake.batches.get(3L).quantity(),"8");eq(fake.batches.get(4L).quantity(),"9");yes(fake.events.contains("CriticalStockLevelReached"),"critical event");
        });
        test("Inventory: overspend and zero rejected without partial deduction",()->{
            var f=new StockFake();var s=new InventoryService(f,TX,CLOCK);fails(()->s.consumeStock(1,b("8")));fails(()->s.consumeStock(1,b("0")));eq(f.batches.get(1L).quantity(),"3");eq(f.batches.get(2L).quantity(),"4");yes(f.version==0,"version unchanged");
        });
        test("Inventory: repeated receipt does not increase stock twice",()->{
            var f=new StockFake();var s=new InventoryService(f,TX,CLOCK);
            s.receiveStock(77,1,b("2"),TODAY.plusDays(2));s.receiveStock(77,1,b("2"),TODAY.plusDays(2));eq(s.list().getFirst().available(TODAY),"9");yes(f.version==1,"one receipt");
        });
        test("Inventory: write-off only expired stock; repeated write-off safe",()->{
            var f=new StockFake();var s=new InventoryService(f,TX,CLOCK);s.writeOffExpiredProducts(1);s.writeOffExpiredProducts(1);eq(f.batches.get(3L).quantity(),"0");eq(f.batches.get(1L).quantity(),"3");yes(f.version==1,"only one write-off");
        });
        test("Inventory: count is read only, stale count rejected",()->{
            var f=new StockFake();var s=new InventoryService(f,TX,CLOCK);
            long count=s.takeInventory(1,1,b("2"));eq(f.batches.get(1L).quantity(),"3");s.consumeStock(1,b("1"));fails(()->s.adjustInventory(count));yes(!f.count(count).applied(),"not applied");
        });
        test("Inventory: fresh count adjusts and replay is idempotent",()->{
            var f=new StockFake();var s=new InventoryService(f,TX,CLOCK);long count=s.takeInventory(1,1,b("2.5"));s.adjustInventory(count);s.adjustInventory(count);eq(f.batches.get(1L).quantity(),"2.5");yes(f.version==1,"one correction");
        });
        test("Orders: lifecycle, two dishes, snapshot, duplicate issue",()->{
            var f=new OrderFake();var s=new OrderCommandHandler(f,TX,CLOCK);long id=s.createOrderDraft();fails(()->s.placeCustomerOrder(id));s.addOrderItem(id,1,1);s.addOrderItem(id,2,2);
            long first=f.items.getFirst().id(),second=f.items.getLast().id();s.changeOrderItem(id,second,1);s.placeCustomerOrder(id);fails(()->s.changeOrderItem(id,first,2));fails(()->s.completeCustomerOrder(id));s.startCooking(id);fails(()->s.cancelCustomerOrder(id));s.markDishPrepared(id,first);yes(f.status==CustomerOrder.Status.COOKING,"must remain cooking");fails(()->s.completeCustomerOrder(id));s.markDishPrepared(id,second);yes(f.status==CustomerOrder.Status.READY,"ready");s.completeCustomerOrder(id);s.completeCustomerOrder(id);yes(f.facts.size()==1,"one fact");eq(f.facts.getFirst().amount(),"510");
        });
        test("Orders: valid cancellation before cooking, removal",()->{
            var f=new OrderFake();var s=new OrderCommandHandler(f,TX,CLOCK);long id=s.createOrderDraft();s.addOrderItem(id,1,1);s.removeOrderItem(id,f.items.getFirst().id());yes(f.items.isEmpty(),"removed");s.addOrderItem(id,2,1);s.placeCustomerOrder(id);s.cancelCustomerOrder(id);yes(f.status==CustomerOrder.Status.CANCELLED&&f.facts.isEmpty(),"no completion");fails(()->s.startCooking(id));
        });
        test("CQRS: query handler uses restaurant timezone and read port",()->{
            var query=new CompletedOrdersQuery((from,to)->{yes(from.equals(Instant.parse("2026-12-18T21:00:00Z")),"start");yes(to.equals(Instant.parse("2026-12-19T21:00:00Z")),"exclusive end");return new CompletedOrdersQuery.Stats(2,b("510"));},RestaurantClock.ZONE);
            yes(query.handle(TODAY,TODAY).count()==2,"stub read port");fails(()->query.handle(TODAY,TODAY.minusDays(1)));
        });
        test("Outbox: failure and replay, acknowledgement after successful send",()->{
            var event=new OrderPort.Completed(12,CLOCK.instant(),b("510"));
            class Queue implements ffn.analytics.ProjectionQueue {
                boolean pending=true;int errors=0,acks=0;
                public List<OrderPort.Completed> pending(){return pending?List.of(event):List.of();}
                public void success(long id){yes(id==12,"id");pending=false;acks++;}
                public void failure(long id,String error){errors++;}
                public void replay(){pending=true;}
            }
            var queue=new Queue();
            new ffn.analytics.OutboxProjector(queue,e->{throw new IllegalStateException("failure");}).tick();
            yes(queue.pending&&queue.errors==1&&queue.acks==0,"retry pending");
            var facts=new ArrayList<OrderPort.Completed>();
            var projector=new ffn.analytics.OutboxProjector(queue,facts::add);projector.tick();
            yes(!queue.pending&&queue.acks==1&&facts.size()==1,"sent and acknowledged");
            projector.replay();projector.tick();
            yes(facts.size()==2&&facts.get(0).equals(facts.get(1)),"repeat has same immutable payload");
        });
        test("Architecture: core has no JDBC, HTTP or adapters; layered purchasing controller only calls service",()->{
            try{
                Path base=Path.of("src/main/java/ffn");
                for(String dir:List.of("inventory/core","orders/core")){
                    try(var paths=Files.walk(base.resolve(dir))){
                        for(var path:paths.filter(x->x.toString().endsWith(".java")).toList()){
                            String source=Files.readString(path);
                            for(String forbidden:List.of("import java.sql","import java.net","import ffn.shared.Database","import ffn.inventory.adapter","import ffn.orders.adapter","import ffn.web","import ffn.analytics","import ffn.purchasing"))
                                yes(!source.contains(forbidden),path+" imports "+forbidden);
                        }
                    }
                }
                String controller=Files.readString(base.resolve("purchasing/web/PurchaseController.java"));
                yes(!controller.contains("ffn.purchasing.persistence")&&!controller.contains("Database")&&!controller.contains("java.sql"),"controller must not access persistence");
                String dao=Files.readString(base.resolve("purchasing/persistence/PurchaseDao.java"));
                yes(!dao.contains("ffn.purchasing.service")&&!dao.contains("ffn.purchasing.web"),"no reverse dependencies");
                String query=Files.readString(base.resolve("analytics/CompletedOrdersQuery.java"));
                yes(!query.contains("ffn.orders")&&!query.contains("Database")&&!query.contains("ClickHouseAdapter"),"query handler must not access write model");
            }catch(java.io.IOException e){throw new AssertionError(e);}
        });
        System.out.println("UNIT TESTS PASSED: "+passed);
    }
    private static final class StockFake implements InventoryPort {
        final Map<Long,StockItem.StockBatch> batches=new LinkedHashMap<>();
        final Set<Long> sources=new HashSet<>();final List<String> events=new ArrayList<>();final Map<Long,Count> counts=new HashMap<>();
        long version=0;boolean critical=false;
        StockFake(){batches.put(1L,new StockItem.StockBatch(1,b("3"),TODAY,false));batches.put(2L,new StockItem.StockBatch(2,b("4"),TODAY.plusDays(4),false));batches.put(3L,new StockItem.StockBatch(3,b("8"),TODAY.minusDays(1),false));batches.put(4L,new StockItem.StockBatch(4,b("9"),TODAY.plusDays(1),true));}
        public StockItem load(long id){return new StockItem(1,"Картофель",b("3"),version,critical,new ArrayList<>(batches.values()));}
        public List<StockItem> all(){return List.of(load(1));}
        public boolean receive(long line,long id,BigDecimal q,LocalDate expiry){if(!sources.add(line))return false;long key=100+line;batches.put(key,new StockItem.StockBatch(key,q,expiry,false));return true;}
        public void quantity(long id,BigDecimal q){var x=batches.get(id);batches.put(id,new StockItem.StockBatch(id,q,x.expiry(),x.blocked()));}
        public void bump(long id){version++;}
        public void critical(long id,boolean yes){critical=yes;}
        public long saveCount(long id,long batch,BigDecimal expected,BigDecimal actual,long ver){long key=counts.size()+1;counts.put(key,new Count(key,id,batch,expected,actual,ver,false));return key;}
        public Count count(long id){return counts.get(id);}
        public List<Count> counts(){return List.copyOf(counts.values());}
        public void applyCount(long id){var c=count(id);counts.put(id,new Count(id,c.productId(),c.batchId(),c.expected(),c.actual(),c.version(),true));}
        public void event(long id,String event,String detail){events.add(event);}
    }
    private static final class OrderFake implements OrderPort {
        CustomerOrder.Status status; final List<CustomerOrder.Item> items=new ArrayList<>();final List<Completed> facts=new ArrayList<>();
        long itemSeq=0;Completed done;
        public long create(){status=CustomerOrder.Status.DRAFT;return 1;}
        public CustomerOrder load(long id){return new CustomerOrder(id,status,items,done==null?null:done.completedAt(),done==null?null:done.amount());}
        public List<CustomerOrder> all(){return List.of(load(1));}
        public List<MenuItem> menu(){return List.of(menu(1),menu(2));}
        public MenuItem menu(long id){return id==1?new MenuItem(1,"Бургер",b("350")):new MenuItem(2,"Фри",b("160"));}
        public void add(long id,MenuItem item,int q){items.add(new CustomerOrder.Item(++itemSeq,item.id(),item.name(),item.price(),q,false));}
        public void change(long id,int q){for(int i=0;i<items.size();i++){var x=items.get(i);if(x.id()==id)items.set(i,new CustomerOrder.Item(id,x.menuId(),x.name(),x.price(),q,x.prepared()));}}
        public void remove(long id){items.removeIf(x->x.id()==id);}
        public void prepared(long id){for(int i=0;i<items.size();i++){var x=items.get(i);if(x.id()==id)items.set(i,new CustomerOrder.Item(id,x.menuId(),x.name(),x.price(),x.quantity(),true));}}
        public void state(long id,CustomerOrder.Status s){status=s;}
        public void completed(Completed fact){done=fact;status=CustomerOrder.Status.COMPLETED;facts.add(fact);}
        public void event(long id,String name,String details){}
    }
}
