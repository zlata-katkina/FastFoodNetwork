package ffn.shared;
public final class BusinessException extends RuntimeException {
    public BusinessException(String message) { super(message); }
    public static void require(boolean valid, String message) {
        if (!valid) throw new BusinessException(message);
    }
}
