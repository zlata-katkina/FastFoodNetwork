package ffn.shared;
import java.time.*;
public final class RestaurantClock {
    public static final ZoneId ZONE=ZoneId.of("Europe/Moscow");
    private RestaurantClock(){}
    public static Clock system(){return Clock.system(ZONE);}
}
