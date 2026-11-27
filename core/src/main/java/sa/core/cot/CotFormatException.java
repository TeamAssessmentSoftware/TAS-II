package sa.core.cot;

/** A CoT message that cannot be decoded. */
public final class CotFormatException extends IllegalArgumentException {

    public CotFormatException(String message) {
        super(message);
    }

    public CotFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
