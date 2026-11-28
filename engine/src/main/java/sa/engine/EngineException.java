package sa.engine;

/** Thrown when the globe cannot start. */
public final class EngineException extends Exception {

    public EngineException(String message, Throwable cause) {
        super(message, cause);
    }
}
