package ffn.web;
import com.sun.net.httpserver.*;
import ffn.shared.*;
import ffn.inventory.core.InventoryService;
import ffn.orders.core.OrderCommandHandler;
import ffn.orders.core.CustomerOrder;
import ffn.purchasing.service.PurchaseService;
import ffn.purchasing.web.PurchaseController;
import ffn.analytics.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Executors;
import static ffn.orders.core.CustomerOrder.Status.*;
public final class WebServer {
    private final PurchaseService purchase;
    private final PurchaseController purchaseController;
    private final InventoryService inventory;
    private final OrderCommandHandler orders;
    private final CompletedOrdersQuery report;
    private final OutboxStore outbox;
    private final OutboxProjector projector;
    private final HistoryReader history;
    private final String csrf=UUID.randomUUID().toString();
    public WebServer(PurchaseService purchase,InventoryService inventory,OrderCommandHandler orders,CompletedOrdersQuery report,OutboxStore outbox,OutboxProjector projector,HistoryReader history){
        this.purchase=purchase;this.purchaseController=new PurchaseController(purchase);this.inventory=inventory;this.orders=orders;this.report=report;this.outbox=outbox;this.projector=projector;this.history=history;
    }
    public void start(int port)throws IOException{
        var server=HttpServer.create(new InetSocketAddress(port),0);
        server.createContext("/",this::handle); server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());server.start();
    }
    private void handle(HttpExchange ex)throws IOException{
        try{
            String path=ex.getRequestURI().getPath();var params=parse(ex.getRequestURI().getRawQuery());
            if(ex.getRequestMethod().equals("POST")){
                var payload=parse(new String(ex.getRequestBody().readNBytes(65536),StandardCharsets.UTF_8));
                if(!csrf.equals(payload.get("csrf"))){send(ex,403,"Запрос отклонен. Обновите страницу.");return;}
                String section=switch(path){case "/purchase"->"purchase";case "/inventory"->"inventory";case "/orders"->"orders";case "/analytics"->"analytics";default->"";};
                if(section.isEmpty()){send(ex,404,"Не найдено");return;}
                String message="Действие выполнено";boolean error=false;long focus=0;
                try{
                    String a=payload.getOrDefault("action","");
                    switch(section){
                        case "purchase" -> {focus=purchaseController.handle(a,payload);if(a.equals("deficit"))message="Менеджер создал черновик закупки #"+focus;}
                        case "inventory" -> stockCommand(a,payload);
                        case "orders" -> focus=orderCommand(a,payload);
                        case "analytics" -> {if(a.equals("replay"))projector.replay();else if(!a.equals("sync"))throw new IllegalArgumentException("Неизвестная команда");projector.tick();message="Попытка обновления завершена. Проверьте очередь и отчет.";}
                    }
                }catch(BusinessException|IllegalArgumentException exx){message=exx.getMessage();error=true;}
                catch(RuntimeException exx){exx.printStackTrace();message="Операция не выполнена: ошибка хранилища или интеграции";error=true;}
                String period = section.equals("analytics") && payload.containsKey("from") && payload.containsKey("to")
                    ? "&from="+enc(payload.get("from"))+"&to="+enc(payload.get("to")) : "";
                ex.getResponseHeaders().set("Location","/"+section+"?message="+enc(message)+period+(error?"&error=1":"")+(focus>0?"#item-"+focus:""));
                ex.sendResponseHeaders(303,-1);
            }else if(ex.getRequestMethod().equals("GET")){
                String content=switch(path){case "/", "/purchase" -> purchasePage();case "/inventory"->stockPage();case "/orders"->ordersPage(false);case "/kitchen"->ordersPage(true);case "/analytics"->analyticsPage(params);case "/history"->historyPage();default->null;};
                if(content==null){send(ex,404,"Страница не найдена");return;}
                send(ex,200,layout(path,params,content));
            }else send(ex,405,"Метод не поддерживается");
        }catch(Exception err){err.printStackTrace();send(ex,500,layout("/",Map.of("error","1","message","Не удалось загрузить данные. Проверьте PostgreSQL."),""));}
        finally{ex.close();}
    }
    private void stockCommand(String a,Map<String,String> p){
        switch(a){
            case "consume" -> inventory.consumeStock(n(p,"product"),q(p,"qty"));
            case "writeoff" -> inventory.writeOffExpiredProducts(n(p,"product"));
            case "count" -> inventory.takeInventory(n(p,"product"),n(p,"batch"),q(p,"actual"));
            case "adjust" -> inventory.adjustInventory(n(p,"count"));
            default -> throw new IllegalArgumentException("Неизвестная команда");
        }
    }
    private long orderCommand(String a,Map<String,String> p){
        long id=Long.parseLong(p.getOrDefault("id","0"));
        switch(a){
            case "create" -> {return orders.createOrderDraft();}
            case "add" -> orders.addOrderItem(id,n(p,"menu"),Integer.parseInt(p.get("qty")));
            case "change" -> orders.changeOrderItem(id,n(p,"item"),Integer.parseInt(p.get("qty")));
            case "remove" -> orders.removeOrderItem(id,n(p,"item"));
            case "place" -> orders.placeCustomerOrder(id);
            case "start" -> orders.startCooking(id);
            case "ready" -> orders.markDishPrepared(id,n(p,"item"));
            case "complete" -> orders.completeCustomerOrder(id);
            case "cancel" -> orders.cancelCustomerOrder(id);
            default -> throw new IllegalArgumentException("Неизвестная команда");
        }
        return id;
    }
    private String purchasePage(){
        var sb=new StringBuilder("<h1>Закупки и поставки</h1><p class='meta'>Заказы поставщикам, контроль доставки и приемка продукции.</p>");
        String suppliers=supplierSelect();
        String products=productSelect();
        sb.append("<section><h2>Новый заказ поставщику</h2>").append(form("purchase","create",suppliers,"Создать черновик")).append("</section>");
        var all=purchase.list();
        if(all.isEmpty())sb.append("<div class='empty'>Заказов поставщикам пока нет.</div>");
        for(var o:all){
            var d=o.delivery();
            sb.append("<section id='item-").append(o.id()).append("'><div class='between'><h2>Заказ #").append(o.id()).append(" · ").append(esc(o.supplier())).append("</h2>").append(chip(o.status())).append("</div>");
            if(d!=null)sb.append("<p>Поставка #").append(d.id()).append(" ").append(chip(d.status())).append(" ").append(esc(d.note())).append("</p>");
            if(!o.lines().isEmpty()){
                sb.append("<div class='rows'>");
                for(var l:o.lines()){
                    sb.append("<div class='line'><span><strong>").append(esc(l.product())).append("</strong> · ").append(l.quantity()).append(" кг · годен до ").append(l.expiry()).append("</span>");
                    if(o.status().equals("DRAFT")){
                        sb.append(form("purchase","change",hidden("id",o.id())+hidden("line",l.id())+number("qty","кг",l.quantity().toPlainString(),"0.001","0.001")+date("expiry","Срок",l.expiry()),"Изменить"));
                        sb.append(form("purchase","remove",hidden("id",o.id())+hidden("line",l.id()),"Удалить","secondary"));
                    }sb.append("</div>");
                }sb.append("</div>");
            }else sb.append("<p class='meta'>Нет позиций</p>");
            String id=hidden("id",o.id());
            if(o.status().equals("DRAFT")){
                sb.append(form("purchase","add",id+products+number("qty","Количество, кг","3","0.001","0.001")+date("expiry","Годен до",inventory.today().plusDays(5)),"Добавить продукт"));
                sb.append(form("purchase","send",id,"Отправить поставщику"));
            }else if(o.status().equals("SENT")){
                sb.append("<p class='meta'>Ответ поставщика имитируется вручную.</p>").append(actions(form("purchase","confirm",id,"Подтверждение поставщика"),form("purchase","refuse",id,"Отказ поставщика","danger")));
            }else if(d!=null){
                switch(d.status()){
                    case "EXPECTED" -> sb.append(form("purchase","dispatch",id,"Зарегистрировать отгрузку"));
                    case "DISPATCHED" -> sb.append(form("purchase","arrive",id,"Зарегистрировать прибытие"));
                    case "ARRIVED" -> sb.append(actions(form("purchase","pass",id+textInput("note","Комментарий","Без замечаний"),"Проверка пройдена"),form("purchase","fail",id+textInput("note","Причина","Нарушена упаковка"),"Отрицательная проверка","danger")));
                    case "CHECK_PASSED" -> sb.append(actions(form("purchase","accept",id,"Принять и оприходовать"),form("purchase","reject",id,"Отклонить при истекшем сроке","secondary")));
                    case "CHECK_FAILED" -> sb.append(form("purchase","reject",id,"Отклонить продукты","danger"));
                    case "REJECTED" -> sb.append(form("purchase","requestReturn",id,"Запросить возврат"));
                    case "RETURN_REQUESTED" -> sb.append(form("purchase","confirmReturn",id,"Подтвердить возврат"));
                    case "ACCEPTED" -> sb.append("<p class='good'>Оприходовано на склад.</p>").append(form("purchase","accept",id,"Повторить приемку (без дубля)","secondary"));
                    default -> {}
                }
            }sb.append("</section>");
        }return sb.toString();
    }
    private String stockPage(){
        var sb=new StringBuilder("<h1>Склад</h1><p class='meta'>Дата ресторана: "+inventory.today()+" · расход по ближайшему сроку годности (FEFO).</p>");
        String suppliers=supplierSelect();
        for(var s:inventory.list()){
            var available=s.available(inventory.today());boolean critical=available.compareTo(s.threshold())<=0;
            sb.append("<section><div class='between'><h2>").append(esc(s.name())).append("</h2>").append(critical?"<span class='chip warning'>Критический запас</span>":"<span class='chip good'>Запаса достаточно</span>").append("</div>");
            sb.append("<div class='metrics'><div><small>Пригодный остаток</small><strong>").append(available).append(" кг</strong></div><div><small>Порог</small><strong>").append(s.threshold()).append(" кг</strong></div><div><small>Версия запаса</small><strong>").append(s.version()).append("</strong></div></div>");
            for(var b:s.batches()){
                sb.append("<div class='line'><span>Партия #").append(b.id()).append(" · <b>").append(b.quantity()).append(" кг</b> · ").append(b.expiry()).append(b.usable(inventory.today())?"":" · <span class='bad'>Непригодна</span>").append("</span>");
                sb.append(form("inventory","count",hidden("product",s.id())+hidden("batch",b.id())+number("actual","Фактически, кг",b.quantity().toPlainString(),"0.001","0"),"Записать подсчет","secondary")).append("</div>");
            }
            sb.append(actions(form("inventory","consume",hidden("product",s.id())+number("qty","Расход, кг","1","0.001","0.001"),"Списать расход"),form("inventory","writeoff",hidden("product",s.id()),"Списать просрочку","secondary")));
            if(critical)sb.append("<div class='notice'><b>Решение менеджера о пополнении</b>").append(form("purchase","deficit",hidden("product",s.id())+suppliers+number("qty","Закупка, кг",s.threshold().subtract(available).add(BigDecimal.ONE).toPlainString(),"0.001","0.001")+date("expiry","Годен до",inventory.today().plusDays(5)),"Создать черновик закупки")).append("</div>");
            sb.append("</section>");
        }
        sb.append("<section><h2>Подсчеты и корректировки</h2>");
        var counts=inventory.counts();
        if(counts.isEmpty())sb.append("<p class='meta'>Записанных подсчетов нет.</p>");
        for(var c:counts){sb.append("<div class='line'><span>Подсчет #").append(c.id()).append(" · партия #").append(c.batchId()).append(" · учет ").append(c.expected()).append(" кг · факт ").append(c.actual()).append(" кг · версия ").append(c.version()).append("</span>");
            if(c.applied())sb.append("<span class='good'>Применен</span>");
            else sb.append(form("inventory","adjust",hidden("count",c.id()),"Скорректировать"));
            sb.append("</div>");
        }return sb.append("</section>").toString();
    }
    private String ordersPage(boolean kitchen){
        StringBuilder sb=new StringBuilder(kitchen?"<h1>Кухонная доска</h1><p class='meta'>Переданные на кухню заказы и заказы к выдаче.</p>":"<h1>Заказы посетителей</h1><p class='meta'>Черновики, приготовление, выдача и история заказов.</p>");
        if(!kitchen)sb.append("<section>").append(form("orders","create","","Создать черновик заказа")).append("</section>");
        String menu="<label>Меню<select name='menu'>";for(var m:orders.menu())menu+="<option value='"+m.id()+"'>"+esc(m.name())+" · "+m.price()+" ₽</option>";menu+="</select></label>";
        var all=orders.orders().stream().filter(o->!kitchen||o.status()==PLACED||o.status()==COOKING||o.status()==READY).toList();
        if(all.isEmpty())sb.append("<div class='empty'>Нет заказов для отображения.</div>");
        for(var o:all){
            sb.append("<section id='item-").append(o.id()).append("'><div class='between'><h2>Заказ #").append(o.id()).append("</h2>").append(chip(o.status().name())).append("</div>");
            String id=hidden("id",o.id());
            for(var i:o.items()){
                String item=hidden("item",i.id());
                sb.append("<div class='line'><span><b>").append(esc(i.name())).append("</b> · ").append(i.quantity()).append(" шт. × ").append(i.price()).append(" ₽ ").append(i.prepared()?" · <span class='good'>Готово</span>":"").append("</span>");
                if(o.status()==DRAFT){sb.append(form("orders","change",id+item+number("qty","Шт.",String.valueOf(i.quantity()),"1","1"),"Изменить","secondary")).append(form("orders","remove",id+item,"Удалить","secondary"));}
                if(o.status()==COOKING&&!i.prepared())sb.append(form("orders","ready",id+item,"Блюдо готово"));
                sb.append("</div>");
            }
            sb.append("<div class='total'>Сумма заказа: <b>").append(o.total()).append(" ₽</b></div>");
            if(o.completedAt()!=null)sb.append("<p class='meta'>Выдан: ").append(format(o.completedAt())).append("</p>");
            if(o.status()==DRAFT)sb.append(form("orders","add",id+menu+number("qty","Шт.","1","1","1"),"Добавить блюдо")).append(form("orders","place",id,"Передать на кухню"));
            if(o.status()==PLACED)sb.append(form("orders","start",id,"Начать приготовление"));
            if(o.status()==READY)sb.append(form("orders","complete",id,"Выдать заказ"));
            if(o.status()==COMPLETED)sb.append(form("orders","complete",id,"Повторить выдачу (без дубля)","secondary"));
            if(o.status()==DRAFT||o.status()==PLACED||o.status()==COOKING||o.status()==READY)sb.append(form("orders","cancel",id,"Отменить заказ","danger"));
            sb.append("</section>");
        }return sb.toString();
    }
    private String analyticsPage(Map<String,String> p){
        LocalDate today=inventory.today();
        var sb=new StringBuilder("<h1>Аналитика выданных заказов</h1><p class='meta'>CompletedOrdersStats · источник ClickHouse · московское время. Сумма заказов не является выручкой.</p>");
        String fromValue=p.getOrDefault("from",today.toString()),toValue=p.getOrDefault("to",today.toString());
        sb.append("<section><form method='get' action='/analytics'>").append(dateValue("from","С",fromValue)).append(dateValue("to","По",toValue)).append("<button>Показать отчет</button></form>");
        try{
            var stats=report.handle(LocalDate.parse(fromValue),LocalDate.parse(toValue));
            sb.append("<div class='metrics'><div><small>Выдано заказов</small><strong>").append(stats.count()).append("</strong></div><div><small>Общая сумма</small><strong>").append(stats.total()).append(" ₽</strong></div></div>");
        }catch(BusinessException|IllegalArgumentException e){sb.append("<p class='bad'>").append(esc(e.getMessage())).append("</p>");}
        catch(RuntimeException e){sb.append("<p class='bad'>Отчет временно недоступен: ошибка ClickHouse. Операционные данные сохранены в PostgreSQL.</p>");}
        sb.append("</section>");
        var s=outbox.status();
        sb.append("<section><h2>Обновление аналитики</h2><div class='metrics'><div><small>Ожидают</small><strong>").append(s.pending()).append("</strong></div><div><small>Передано</small><strong>").append(s.delivered()).append("</strong></div><div><small>С ошибкой</small><strong>").append(s.errors()).append("</strong></div></div>");
        String period=hidden("from",fromValue)+hidden("to",toValue);
        sb.append("<p>Автоматическая попытка каждые 5 секунд после завершения предыдущей. При сбое события остаются в очереди.</p>").append(actions(form("analytics","sync",period,"Обновить сейчас"),form("analytics","replay",period,"Повторно обработать выданные заказы","secondary"))).append("</section>");
        return sb.toString();
    }
    private String historyPage(){
        var sb=new StringBuilder("<h1>История событий</h1><p class='meta'>Последние 200 совершившихся бизнес-фактов.</p><section>");
        for(var e:history.list())sb.append("<div class='line'><div><b>").append(esc(e.name())).append("</b><br><span class='meta'>").append(esc(e.context())).append(" #").append(e.aggregateId()).append(" · ").append(esc(e.details())).append("</span></div><span class='meta'>").append(format(e.time().toInstant())).append("</span></div>");
        return sb.append("</section>").toString();
    }
    private String supplierSelect(){String out="<label>Поставщик<select name='supplier'>";for(var s:purchase.suppliers())out+="<option value='"+s.id()+"'>"+esc(s.name())+"</option>";return out+"</select></label>";}
    private String productSelect(){String out="<label>Продукт<select name='product'>";for(var s:inventory.list())out+="<option value='"+s.id()+"'>"+esc(s.name())+"</option>";return out+"</select></label>";}
    private String form(String page,String action,String fields,String label){return form(page,action,fields,label,"primary");}
    private String form(String page,String action,String fields,String label,String cls){return "<form method='post' action='/"+page+"'>"+hidden("csrf",csrf)+hidden("action",action)+fields+"<button class='"+cls+"'>"+esc(label)+"</button></form>";}
    private static String hidden(String name,Object value){return "<input type='hidden' name='"+name+"' value='"+esc(String.valueOf(value))+"'>";}
    private static String textInput(String name,String label,String value){return "<label>"+esc(label)+"<input name='"+name+"' value='"+esc(value)+"' maxlength='200'></label>";}
    private static String number(String name,String label,String value,String step,String min){return "<label>"+esc(label)+"<input required type='number' name='"+name+"' min='"+min+"' step='"+step+"' value='"+esc(value)+"'></label>";}
    private static String date(String name,String label,LocalDate value){return dateValue(name,label,value.toString());}
    private static String dateValue(String name,String label,String value){return "<label>"+esc(label)+"<input required type='date' name='"+name+"' value='"+esc(value)+"'></label>";}
    private static String actions(String... forms){return "<div class='actions'>"+String.join("",forms)+"</div>";}
    private static String chip(String state){
        String ru=switch(state){case "DRAFT"->"Черновик";case "SENT"->"Отправлен";case "CONFIRMED"->"Подтвержден";case "REJECTED"->"Отклонен";case "EXPECTED"->"Ожидается";case "DISPATCHED"->"Отгружена";case "ARRIVED"->"Прибыла";case "CHECK_PASSED"->"Проверка пройдена";case "CHECK_FAILED"->"Проверка не пройдена";case "ACCEPTED"->"Принята";case "RETURN_REQUESTED"->"Возврат запрошен";case "RETURNED"->"Возвращена";case "CANCELLED"->"Отменен";case "PLACED"->"На кухне";case "COOKING"->"Готовится";case "READY"->"Готов к выдаче";case "COMPLETED"->"Выдан";default->state;};
        return "<span class='chip' title='"+state+"'>"+ru+"</span>";
    }
    private static long n(Map<String,String> p,String key){return Long.parseLong(p.get(key));}
    private static BigDecimal q(Map<String,String> p,String key){return new BigDecimal(p.get(key));}
    private static String format(Instant time){return DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss").withZone(RestaurantClock.ZONE).format(time);}
    private static String enc(String x){return URLEncoder.encode(x==null?"Ошибка":x,StandardCharsets.UTF_8);}
    private static String esc(String x){return x==null?"":x.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&#39;");}
    private static Map<String,String> parse(String data){
        Map<String,String> map=new HashMap<>();if(data!=null&&!data.isEmpty())for(String part:data.split("&")){String[] a=part.split("=",2);map.put(URLDecoder.decode(a[0],StandardCharsets.UTF_8),URLDecoder.decode(a.length==2?a[1]:"",StandardCharsets.UTF_8));}return map;
    }
    private static void send(HttpExchange ex,int status,String html)throws IOException{
        byte[] bytes=html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type","text/html; charset=UTF-8");
        ex.getResponseHeaders().set("Cache-Control","no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options","nosniff");
        ex.getResponseHeaders().set("Content-Security-Policy","default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
        ex.sendResponseHeaders(status,bytes.length);ex.getResponseBody().write(bytes);
    }
    private static String link(String current,String url,String name){return "<a "+((current.equals(url)||current.equals("/")&&url.equals("/purchase"))?"class='active'":"")+" href='"+url+"'>"+name+"</a>";}
    private static String layout(String path,Map<String,String> params,String content){
        return """
        <!doctype html><html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><title>FastFood Network</title>
        <style>
        :root{font-family:system-ui,-apple-system,Arial,sans-serif;color:#252235;background:#f8f8fb;font-size:15px;--accent:#6435b6;--line:#e1deeb}
        *{box-sizing:border-box}body{margin:0}aside{width:235px;position:fixed;inset:0 auto 0 0;background:#fff;border-right:1px solid var(--line);color:#5429a3;padding:27px 18px;display:flex;flex-direction:column;gap:6px}
        .brand{font-size:21px;font-weight:700;letter-spacing:-.7px;margin:0 12px 28px}
        nav{display:grid;gap:4px}nav a{color:#464154;text-decoration:none;padding:11px 13px;border-radius:6px}nav a.active,nav a:hover{background:#6435b6;color:white;font-weight:650}main{margin-left:235px;padding:35px clamp(18px,4vw,70px) 65px;max-width:1450px}h1{font-size:32px;letter-spacing:-.9px;margin:0 0 8px}h2{font-size:19px;margin:0 0 10px}p{margin:8px 0 14px;line-height:1.55}.meta,small{color:#666173}
        section{background:white;border:1px solid var(--line);border-radius:6px;padding:20px;margin:16px 0;scroll-margin-top:12px}.between,.line,.actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}.between{justify-content:space-between;margin-bottom:8px}.line{padding:10px 0;border-bottom:1px solid var(--line)}.line:last-child{border-bottom:0}.line>span:first-child,.line>div:first-child{min-width:180px;flex:1}
        form{display:flex;gap:8px;align-items:flex-end;flex-wrap:wrap;margin:7px 0}label{display:flex;flex-direction:column;font-size:12px;font-weight:600;color:#476257;gap:4px}
        input,select{font:inherit;font-weight:400;border:1px solid #ccc7da;border-radius:5px;padding:8px;background:#fff;color:#282431;max-width:220px;min-height:36px}input[type=number]{width:105px}button{font:inherit;font-weight:650;background:var(--accent);border:1px solid transparent;color:#fff;padding:8px 13px;border-radius:6px;min-height:36px;cursor:pointer}button:hover{filter:brightness(.91)}.secondary{background:#f6f3fd;color:#51289b;border-color:#dad2ec}.danger{background:#a74236}.chip{display:inline-block;background:#ece6fb;color:#522c96;border-radius:4px;padding:5px 11px;font-size:12px;font-weight:650}.warning{background:#fff0d6;color:#805000}.bad{color:#ab3026}.good{color:#5631a6}.notice{background:#fff7e5;padding:12px;border-radius:6px;margin-top:12px}.metrics{display:flex;gap:14px;flex-wrap:wrap;margin:13px 0}.metrics>div{background:#f6f4fb;padding:12px 16px;flex:1;min-width:125px;border-radius:7px}.metrics strong{font-size:22px;display:block;margin-top:4px}.total{margin:12px 0}.flash{background:#f0ebff;border-left:4px solid #6435b6;padding:12px;margin:0 0 16px;border-radius:4px}.flash.error{background:#fbe4e0;border-color:#ad4032}.empty{padding:25px;border:1px dashed var(--line);border-radius:8px;color:#666173}
        @media(max-width:720px){aside{position:static;width:auto;padding:12px}.brand{margin:4px 8px}nav{display:flex;flex-wrap:wrap;gap:0}nav a{padding:8px}main{margin:0;padding:20px 12px}section{padding:12px}.metrics strong{font-size:18px}}
        </style></head><body><aside><div class="brand">FastFood Network</div><nav>
        """+link(path,"/purchase","Закупки")+link(path,"/inventory","Склад")+link(path,"/orders","Заказы")+link(path,"/kitchen","Кухонная доска")+link(path,"/analytics","Аналитика")+link(path,"/history","История событий")+"</nav></aside><main>"+
            (params.containsKey("message")?"<div role='status' class='flash "+(params.containsKey("error")?"error":"")+"'>"+esc(params.get("message"))+"</div>":"")+content+"</main></body></html>";
    }
}
