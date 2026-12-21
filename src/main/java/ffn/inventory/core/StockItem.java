package ffn.inventory.core;
import ffn.shared.BusinessException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import static java.math.BigDecimal.ZERO;
public record StockItem(long id,String name,BigDecimal threshold,long version,boolean critical,List<StockBatch> batches) {
    public StockItem { batches=List.copyOf(batches); }
    public record StockBatch(long id,BigDecimal quantity,LocalDate expiry,boolean blocked) {
        public boolean usable(LocalDate today){return !blocked&&!expiry.isBefore(today);}
    }
    public record Deduction(long batchId,BigDecimal remaining){}
    public BigDecimal available(LocalDate today){
        return batches.stream().filter(b->b.usable(today)).map(StockBatch::quantity).reduce(ZERO,BigDecimal::add);
    }
    public List<Deduction> consume(BigDecimal quantity,LocalDate today){
        positive(quantity);
        BusinessException.require(quantity.compareTo(available(today))<=0,"Расход превышает пригодный остаток");
        var plan=new ArrayList<Deduction>(); BigDecimal left=quantity;
        for(var b:batches.stream().filter(b->b.usable(today)).sorted(Comparator.comparing(StockBatch::expiry).thenComparingLong(StockBatch::id)).toList()){
            if(left.signum()==0)break;
            BigDecimal take=left.min(b.quantity());
            if(take.signum()>0)plan.add(new Deduction(b.id(),b.quantity().subtract(take)));
            left=left.subtract(take);
        }
        return plan;
    }
    public static void positive(BigDecimal q){BusinessException.require(q!=null&&q.signum()>0&&q.scale()<=3&&q.compareTo(new BigDecimal("99999999999"))<=0,"Количество должно быть положительным, до трёх знаков после запятой");}
    public StockBatch batch(long id){return batches.stream().filter(b->b.id()==id).findFirst().orElseThrow(()->new BusinessException("Партия не найдена"));}
}
