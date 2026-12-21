package ffn.analytics;
import java.math.BigDecimal;
import java.time.*;
import static ffn.shared.BusinessException.require;
public final class CompletedOrdersQuery {
    public record Stats(long count,BigDecimal total){}
    @FunctionalInterface public interface ReadModel {Stats between(Instant startInclusive,Instant endExclusive);}
    private final ReadModel read;
    private final ZoneId zone;
    public CompletedOrdersQuery(ReadModel read,ZoneId zone){this.read=read;this.zone=zone;}
    public Stats handle(LocalDate from,LocalDate through){
        require(from!=null&&through!=null&&!from.isAfter(through),"Начальная дата должна быть не позже конечной");
        return read.between(from.atStartOfDay(zone).toInstant(),through.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
