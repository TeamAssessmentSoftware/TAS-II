package sa.app.keychain;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;
import static sa.app.keychain.Native.call;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The macOS keychain: one generic password per key in the login keychain, through the Security framework,
 * the way Keychain Access lists them (service TAS II, account the key's name).
 */
final class MacKeychain implements Keychain {

    private static final int NOT_FOUND = -25300;   // errSecItemNotFound
    private static final int UTF8 = 0x08000100;    // kCFStringEncodingUTF8

    private final String service;
    private final MethodHandle createString;
    private final MethodHandle createData;
    private final MethodHandle createDictionary;
    private final MethodHandle dataLength;
    private final MethodHandle dataBytes;
    private final MethodHandle cString;
    private final MethodHandle release;
    private final MethodHandle add;
    private final MethodHandle copyMatching;
    private final MethodHandle update;
    private final MethodHandle delete;
    private final MethodHandle errorText;
    private final MemorySegment keyCallBacks;
    private final MemorySegment valueCallBacks;
    private final MemorySegment yes;
    private final MemorySegment itemClass;
    private final MemorySegment genericPassword;
    private final MemorySegment serviceAttr;
    private final MemorySegment accountAttr;
    private final MemorySegment labelAttr;
    private final MemorySegment valueData;
    private final MemorySegment returnData;
    private final MemorySegment matchLimit;
    private final MemorySegment matchOne;

    MacKeychain(String service) {
        this.service = service;
        Linker linker = Linker.nativeLinker();
        Arena arena = Arena.global();
        SymbolLookup cf = SymbolLookup.libraryLookup(
            "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", arena);
        SymbolLookup sec = SymbolLookup.libraryLookup("/System/Library/Frameworks/Security.framework/Security", arena);
        createString = linker.downcallHandle(cf.findOrThrow("CFStringCreateWithCString"),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_INT));
        createData = linker.downcallHandle(cf.findOrThrow("CFDataCreate"),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, JAVA_LONG));
        createDictionary = linker.downcallHandle(cf.findOrThrow("CFDictionaryCreate"),
            FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS));
        dataLength = linker.downcallHandle(cf.findOrThrow("CFDataGetLength"), FunctionDescriptor.of(JAVA_LONG, ADDRESS));
        dataBytes = linker.downcallHandle(cf.findOrThrow("CFDataGetBytePtr"), FunctionDescriptor.of(ADDRESS, ADDRESS));
        cString = linker.downcallHandle(cf.findOrThrow("CFStringGetCString"),
            FunctionDescriptor.of(JAVA_BYTE, ADDRESS, ADDRESS, JAVA_LONG, JAVA_INT));
        release = linker.downcallHandle(cf.findOrThrow("CFRelease"), FunctionDescriptor.ofVoid(ADDRESS));
        add = linker.downcallHandle(sec.findOrThrow("SecItemAdd"), FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        copyMatching = linker.downcallHandle(sec.findOrThrow("SecItemCopyMatching"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        update = linker.downcallHandle(sec.findOrThrow("SecItemUpdate"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        delete = linker.downcallHandle(sec.findOrThrow("SecItemDelete"), FunctionDescriptor.of(JAVA_INT, ADDRESS));
        errorText = linker.downcallHandle(sec.findOrThrow("SecCopyErrorMessageString"),
            FunctionDescriptor.of(ADDRESS, JAVA_INT, ADDRESS));
        keyCallBacks = cf.findOrThrow("kCFTypeDictionaryKeyCallBacks");
        valueCallBacks = cf.findOrThrow("kCFTypeDictionaryValueCallBacks");
        yes = constant(cf, "kCFBooleanTrue");
        itemClass = constant(sec, "kSecClass");
        genericPassword = constant(sec, "kSecClassGenericPassword");
        serviceAttr = constant(sec, "kSecAttrService");
        accountAttr = constant(sec, "kSecAttrAccount");
        labelAttr = constant(sec, "kSecAttrLabel");
        valueData = constant(sec, "kSecValueData");
        returnData = constant(sec, "kSecReturnData");
        matchLimit = constant(sec, "kSecMatchLimit");
        matchOne = constant(sec, "kSecMatchLimitOne");
    }

    // a framework constant is a global variable holding a CF object; this reads the object
    private static MemorySegment constant(SymbolLookup lib, String name) {
        return lib.findOrThrow(name).reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0);
    }

    @Override
    public synchronized String get(String name) throws IOException {
        try (Refs r = new Refs()) {
            MemorySegment query = query(r, name, returnData, yes, matchLimit, matchOne);
            MemorySegment out = r.arena.allocate(ADDRESS);
            int status = call(() -> (int) copyMatching.invokeExact(query, out));
            if (status == NOT_FOUND) {
                return null;
            }
            check(status);
            MemorySegment data = r.keep(out.get(ADDRESS, 0));
            long n = call(() -> (long) dataLength.invokeExact(data));
            MemorySegment bytes = call(() -> (MemorySegment) dataBytes.invokeExact(data)).reinterpret(n);
            return new String(bytes.toArray(JAVA_BYTE), StandardCharsets.UTF_8);
        }
    }

    @Override
    public synchronized void put(String name, String secret) throws IOException {
        try (Refs r = new Refs()) {
            MemorySegment data = r.data(secret);
            MemorySegment query = query(r, name);
            MemorySegment change = r.dictionary(valueData, data);
            int status = call(() -> (int) update.invokeExact(query, change));
            if (status == NOT_FOUND) {
                MemorySegment item = query(r, name, labelAttr, r.string(service + " " + name), valueData, data);
                status = call(() -> (int) add.invokeExact(item, MemorySegment.NULL));
            }
            check(status);
        }
    }

    @Override
    public synchronized void remove(String name) throws IOException {
        try (Refs r = new Refs()) {
            MemorySegment query = query(r, name);
            int status = call(() -> (int) delete.invokeExact(query));
            if (status != NOT_FOUND) {
                check(status);
            }
        }
    }

    @Override
    public String where() {
        return "your login keychain";
    }

    private MemorySegment query(Refs r, String name, MemorySegment... more) {
        MemorySegment[] base = {itemClass, genericPassword, serviceAttr, r.string(service), accountAttr, r.string(name)};
        MemorySegment[] all = Arrays.copyOf(base, base.length + more.length);
        System.arraycopy(more, 0, all, base.length, more.length);
        return r.dictionary(all);
    }

    private void check(int status) throws IOException {
        if (status == 0) {
            return;
        }
        String text = "error " + status;
        try (Refs r = new Refs()) {
            MemorySegment message = call(() -> (MemorySegment) errorText.invokeExact(status, MemorySegment.NULL));
            if (message.address() != 0) {
                r.keep(message);
                MemorySegment buf = r.arena.allocate(512);
                byte ok = call(() -> (byte) cString.invokeExact(message, buf, 512L, UTF8));
                if (ok != 0) {
                    text = buf.getString(0) + " (" + status + ")";
                }
            }
        }
        throw new IOException("keychain: " + text);
    }

    /** The CoreFoundation objects one call makes, released together when it ends. */
    private final class Refs implements AutoCloseable {

        final Arena arena = Arena.ofConfined();
        private final List<MemorySegment> made = new ArrayList<>();

        MemorySegment keep(MemorySegment ref) {
            if (ref.address() == 0) {
                throw new IllegalStateException("CoreFoundation returned nothing");
            }
            made.add(ref);
            return ref;
        }

        MemorySegment string(String s) {
            MemorySegment c = arena.allocateFrom(s);
            return keep(call(() -> (MemorySegment) createString.invokeExact(MemorySegment.NULL, c, UTF8)));
        }

        // CFDataCreate copies the bytes, so the copy made here is wiped straight after
        MemorySegment data(String secret) {
            byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
            MemorySegment raw = arena.allocateFrom(JAVA_BYTE, bytes);
            Arrays.fill(bytes, (byte) 0);
            try {
                return keep(call(() -> (MemorySegment) createData.invokeExact(MemorySegment.NULL, raw,
                    raw.byteSize())));
            } finally {
                raw.fill((byte) 0);
            }
        }

        MemorySegment dictionary(MemorySegment... keysAndValues) {
            int n = keysAndValues.length / 2;
            MemorySegment keys = arena.allocate(ADDRESS, n);
            MemorySegment values = arena.allocate(ADDRESS, n);
            for (int i = 0; i < n; i++) {
                keys.setAtIndex(ADDRESS, i, keysAndValues[2 * i]);
                values.setAtIndex(ADDRESS, i, keysAndValues[2 * i + 1]);
            }
            return keep(call(() -> (MemorySegment) createDictionary.invokeExact(MemorySegment.NULL, keys, values,
                (long) n, keyCallBacks, valueCallBacks)));
        }

        @Override
        public void close() {
            for (MemorySegment ref : made) {
                call(() -> {
                    release.invokeExact(ref);
                    return null;
                });
            }
            arena.close();
        }
    }
}
