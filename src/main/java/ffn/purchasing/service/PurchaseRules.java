package ffn.purchasing.service;
import static ffn.shared.BusinessException.require;
public final class PurchaseRules {
    private PurchaseRules(){}
    public static void state(String actual,String expected){require(expected.equals(actual),"Недопустимый переход: "+actual+" (ожидается "+expected+")");}
    public static void send(String status,boolean empty){state(status,"DRAFT");require(!empty,"Нельзя отправить пустой заказ поставщику");}
    public static void acceptance(String status){state(status,"CHECK_PASSED");}
}
