package ffn.purchasing.web;
import ffn.purchasing.service.PurchaseService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
public final class PurchaseController {
    private final PurchaseService service;
    public PurchaseController(PurchaseService service){this.service=service;}
    public long handle(String action,Map<String,String> p){
        long id=Long.parseLong(p.getOrDefault("id","0"));
        switch(action){
            case "create" -> {return service.createSupplyOrder(n(p,"supplier"));}
            case "deficit" -> {return service.createFromShortage(n(p,"supplier"),n(p,"product"),q(p),date(p));}
            case "add" -> service.addLine(id,n(p,"product"),q(p),date(p));
            case "change" -> service.changeLine(id,n(p,"line"),q(p),date(p));
            case "remove" -> service.removeLine(id,n(p,"line"));
            case "send" -> service.sendSupplyOrder(id);
            case "confirm" -> service.registerSupplierResponse(id,true);
            case "refuse" -> service.registerSupplierResponse(id,false);
            case "dispatch" -> service.registerDeliveryDispatch(id);
            case "arrive" -> service.registerDeliveryArrival(id);
            case "pass" -> service.checkProducts(id,true,p.get("note"));
            case "fail" -> service.checkProducts(id,false,p.get("note"));
            case "accept" -> service.acceptProducts(id);
            case "reject" -> service.rejectProducts(id);
            case "requestReturn" -> service.requestReturn(id);
            case "confirmReturn" -> service.confirmReturn(id);
            default -> throw new IllegalArgumentException("Неизвестная команда");
        }
        return id;
    }
    private static long n(Map<String,String> p,String key){return Long.parseLong(p.get(key));}
    private static BigDecimal q(Map<String,String> p){return new BigDecimal(p.get("qty"));}
    private static LocalDate date(Map<String,String> p){return LocalDate.parse(p.get("expiry"));}
}
