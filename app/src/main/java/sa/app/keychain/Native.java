package sa.app.keychain;

/** Runs one call into a system library for the keychains. */
final class Native {

    /** A call through a downcall handle, which declares Throwable but throws nothing checked. */
    @FunctionalInterface
    interface Call<T> {
        T run() throws Throwable;
    }

    private Native() {
    }

    static <T> T call(Call<T> c) {
        try {
            return c.run();
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
