package ffn.analytics;
import ffn.orders.core.OrderPort.Completed;
import ffn.shared.Database;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.math.BigDecimal;
public final class ClickHouseAdapter implements ProjectionSink,CompletedOrdersQuery.ReadModel {
    private final URI uri;private final String user,password;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    public ClickHouseAdapter(String url,String user,String password){this.uri=URI.create(url);this.user=user;this.password=password;}
    public static ClickHouseAdapter fromEnv(){return new ClickHouseAdapter(Database.env("CH_URL","http://localhost:8123/"),Database.env("CH_USER","fastfood"),Database.env("CH_PASSWORD","fastfood_demo"));}
    private String sql(String query){
        try {
            var request=HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(3)).header("X-ClickHouse-User",user).header("X-ClickHouse-Key",password)
                .POST(HttpRequest.BodyPublishers.ofString(query)).build();
            HttpResponse<String> response;
            try {
                response=http.send(request,HttpResponse.BodyHandlers.ofString());
            } catch(HttpTimeoutException timeout) {
                if(!query.startsWith("SELECT "))throw timeout;
                response=http.send(request,HttpResponse.BodyHandlers.ofString());
            }
            if(response.statusCode()!=200)throw new IllegalStateException("ClickHouse HTTP "+response.statusCode());
            return response.body();
        }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException("Обновление прервано",ex);}
        catch(java.io.IOException ex){throw new IllegalStateException("ClickHouse недоступен",ex);}
    }
    private static String timestamp(Instant time){return "fromUnixTimestamp64Milli("+time.toEpochMilli()+")";}
    @Override public void append(Completed e){
        sql("INSERT INTO fastfood.completed_order_facts (order_id,completed_at,total) SELECT "+e.orderId()+","+timestamp(e.completedAt())+",toDecimal64('"+e.amount().toPlainString()+"',2)");
    }
    @Override public CompletedOrdersQuery.Stats between(Instant start,Instant end){
        String result=sql("SELECT count(), sum(amount) FROM fastfood.CompletedOrdersStats WHERE issued_at >= "+timestamp(start)+" AND issued_at < "+timestamp(end)+" FORMAT TabSeparated").strip();
        String[] parts=result.split("\\t");
        return new CompletedOrdersQuery.Stats(Long.parseLong(parts[0]),new BigDecimal(parts[1]));
    }
}
