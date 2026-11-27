package sa.engine;

/** The globe could not start: no usable OpenGL 4.1, or the native library is missing or broken. */
public final class EngineException extends Exception {

    public EngineException(String message, Throwable cause) {
        super(message, cause);
    }
}
