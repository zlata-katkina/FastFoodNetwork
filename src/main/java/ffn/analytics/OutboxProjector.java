package ffn.analytics;
public final class OutboxProjector {
    private final ProjectionQueue store;
    private final ProjectionSink sink;
    public OutboxProjector(ProjectionQueue store,ProjectionSink sink){this.store=store;this.sink=sink;}
    public synchronized void tick(){
        for(var e:store.pending()){
            try{sink.append(e);store.success(e.orderId());}
            catch(RuntimeException ex){store.failure(e.orderId(),ex.getMessage()==null?"Ошибка обновления":ex.getMessage());break;}
        }
    }
    public synchronized void replay(){store.replay();}
}
