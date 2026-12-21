package ffn.shared;
import java.sql.*;
import java.util.*;
import java.util.function.Supplier;
public final class Database implements UnitOfWork {
    private final String url,user,password;
    private final ThreadLocal<Connection> current = new ThreadLocal<>();
    public Database(String url,String user,String password){this.url=url;this.user=user;this.password=password;}
    public static Database fromEnv(){return new Database(env("PG_URL","jdbc:postgresql://localhost:5432/fastfood"),env("PG_USER","fastfood"),env("PG_PASSWORD","fastfood_demo"));}
    public static String env(String key,String def){return System.getenv().getOrDefault(key,def);}
    @Override public <T> T transaction(Supplier<T> operation){
        if(current.get()!=null) return operation.get();
        try(Connection c=DriverManager.getConnection(url,user,password)){
            c.setAutoCommit(false); current.set(c);
            try {
                try(Statement st=c.createStatement()){st.execute("SELECT pg_advisory_xact_lock(18261)");}
                T result=operation.get(); c.commit(); return result;
            } catch(RuntimeException|SQLException ex){
                try{c.rollback();}catch(SQLException suppressed){ex.addSuppressed(suppressed);}
                throw ex;
            } finally{current.remove();}
        } catch(SQLException ex){throw new IllegalStateException("Ошибка PostgreSQL",ex);}
    }
    private Connection connection(){Connection c=current.get();if(c==null)throw new IllegalStateException("Нет транзакции");return c;}
    private PreparedStatement prepare(String sql,Object...args)throws SQLException{
        PreparedStatement p=connection().prepareStatement(sql);
        for(int i=0;i<args.length;i++)p.setObject(i+1,args[i]);
        return p;
    }
    public int execute(String sql,Object...args){
        try(PreparedStatement p=prepare(sql,args)){return p.executeUpdate();}
        catch(SQLException ex){throw new IllegalStateException("Ошибка SQL",ex);}
    }
    @FunctionalInterface public interface Mapper<T>{T map(ResultSet rs)throws SQLException;}
    public <T> List<T> query(String sql,Mapper<T> mapper,Object...args){
        try(PreparedStatement p=prepare(sql,args);ResultSet rs=p.executeQuery()){
            List<T> result=new ArrayList<>();while(rs.next()) result.add(mapper.map(rs));return result;
        }catch(SQLException ex){throw new IllegalStateException("Ошибка SQL",ex);}
    }
    public <T> T one(String sql,Mapper<T> mapper,Object...args){
        List<T> rows=query(sql,mapper,args);if(rows.size()!=1)throw new BusinessException("Запись не найдена или результат неоднозначен");return rows.getFirst();
    }
    public long id(String sql,Object...args){return one(sql,rs->rs.getLong(1),args);}
    public void event(String ctx,long id,String name,String details){execute("INSERT INTO business_events(context,aggregate_id,event_name,details) VALUES(?,?,?,?)",ctx,id,name,details);}
}
