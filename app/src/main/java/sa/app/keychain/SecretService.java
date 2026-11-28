package sa.app.keychain;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static sa.app.keychain.Native.call;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;

/**
 * The Linux keychain: the desktop's Secret Service (GNOME Keyring, or KWallet on KDE) through libsecret. Each
 * key is one item in the default keyring, found by the attributes application and name.
 */
final class SecretService implements Keychain {

    // libsecret's SecretSchema: a name, flags, up to 32 (name, type) attributes, then reserved fields
    private static final StructLayout ATTRIBUTE = MemoryLayout.structLayout(ADDRESS.withName("name"),
        JAVA_INT.withName("type"), MemoryLayout.paddingLayout(4));
    private static final StructLayout SCHEMA = MemoryLayout.structLayout(ADDRESS.withName("name"),
        JAVA_INT.withName("flags"), MemoryLayout.paddingLayout(4),
        MemoryLayout.sequenceLayout(32, ATTRIBUTE).withName("attributes"), JAVA_INT.withName("reserved"),
        MemoryLayout.paddingLayout(4), MemoryLayout.sequenceLayout(7, ADDRESS).withName("reserved1to7"));

    private final String service;
    private final MethodHandle store;
    private final MethodHandle lookup;
    private final MethodHandle clear;
    private final MethodHandle free;
    private final MethodHandle freeError;
    private final MemorySegment schema;

    SecretService(String service) {
        this.service = service;
        Linker linker = Linker.nativeLinker();
        Arena arena = Arena.global();
        SymbolLookup secret = SymbolLookup.libraryLookup("libsecret-1.so.0", arena);
        SymbolLookup glib = SymbolLookup.libraryLookup("libglib-2.0.so.0", arena);
        // these take the attribute names and values after the fixed arguments, ended by a null
        store = linker.downcallHandle(secret.findOrThrow("secret_password_store_sync"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS,
                ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS), Linker.Option.firstVariadicArg(6));
        lookup = linker.downcallHandle(secret.findOrThrow("secret_password_lookup_sync"),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
            Linker.Option.firstVariadicArg(3));
        clear = linker.downcallHandle(secret.findOrThrow("secret_password_clear_sync"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
            Linker.Option.firstVariadicArg(3));
        free = linker.downcallHandle(secret.findOrThrow("secret_password_free"), FunctionDescriptor.ofVoid(ADDRESS));
        freeError = linker.downcallHandle(glib.findOrThrow("g_error_free"), FunctionDescriptor.ofVoid(ADDRESS));
        // two string attributes; the zeroed third one ends the list
        schema = arena.allocate(SCHEMA);
        schema.fill((byte) 0);
        schema.set(ADDRESS, 0, arena.allocateFrom("tas-ii"));
        long attributes = SCHEMA.byteOffset(MemoryLayout.PathElement.groupElement("attributes"));
        schema.set(ADDRESS, attributes, arena.allocateFrom("application"));
        schema.set(ADDRESS, attributes + ATTRIBUTE.byteSize(), arena.allocateFrom("name"));
    }

    @Override
    public synchronized String get(String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment error = error(arena);
            MemorySegment found = call(() -> (MemorySegment) lookup.invokeExact(schema, MemorySegment.NULL, error,
                arena.allocateFrom("application"), arena.allocateFrom(service), arena.allocateFrom("name"),
                arena.allocateFrom(name), MemorySegment.NULL));
            check(error);
            if (found.address() == 0) {
                return null;
            }
            try {
                return found.reinterpret(Long.MAX_VALUE).getString(0);
            } finally {
                // libsecret wipes the copy before freeing it
                call(() -> {
                    free.invokeExact(found);
                    return null;
                });
            }
        }
    }

    @Override
    public synchronized void put(String name, String secret) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment error = error(arena);
            MemorySegment password = arena.allocateFrom(secret);
            try {
                int saved = call(() -> (int) store.invokeExact(schema, MemorySegment.NULL,
                    arena.allocateFrom(service + " " + name), password, MemorySegment.NULL, error,
                    arena.allocateFrom("application"), arena.allocateFrom(service), arena.allocateFrom("name"),
                    arena.allocateFrom(name), MemorySegment.NULL));
                check(error);
                if (saved == 0) {
                    throw new IOException("the keyring did not save " + name);
                }
            } finally {
                password.fill((byte) 0);
            }
        }
    }

    @Override
    public synchronized void remove(String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment error = error(arena);
            // false without an error only means there was nothing to remove
            int ignored = call(() -> (int) clear.invokeExact(schema, MemorySegment.NULL, error,
                arena.allocateFrom("application"), arena.allocateFrom(service), arena.allocateFrom("name"),
                arena.allocateFrom(name), MemorySegment.NULL));
            check(error);
        }
    }

    @Override
    public String where() {
        return "your desktop keyring";
    }

    private static MemorySegment error(Arena arena) {
        MemorySegment e = arena.allocate(ADDRESS);
        e.set(ADDRESS, 0, MemorySegment.NULL);
        return e;
    }

    // a GError is (domain, code, message); the message says what failed, such as no Secret Service running
    private void check(MemorySegment error) throws IOException {
        MemorySegment e = error.get(ADDRESS, 0);
        if (e.address() == 0) {
            return;
        }
        String message = e.reinterpret(16).get(ADDRESS, 8).reinterpret(Long.MAX_VALUE).getString(0);
        call(() -> {
            freeError.invokeExact(e);
            return null;
        });
        throw new IOException(message);
    }
}
