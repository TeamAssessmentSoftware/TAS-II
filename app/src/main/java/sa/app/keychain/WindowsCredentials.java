package sa.app.keychain;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The Windows keychain: one generic credential per key in Credential Manager, named "TAS II/" and the key's
 * name, kept for this user on this computer.
 */
final class WindowsCredentials implements Keychain {

    private static final int GENERIC = 1;          // CRED_TYPE_GENERIC
    private static final int LOCAL_MACHINE = 2;    // CRED_PERSIST_LOCAL_MACHINE: this user, not roamed
    private static final int NOT_FOUND = 1168;     // ERROR_NOT_FOUND
    private static final int MAX_BLOB = 5 * 512;   // CRED_MAX_CREDENTIAL_BLOB_SIZE
    // CREDENTIALW as 64-bit Windows lays it out
    private static final StructLayout CREDENTIAL = MemoryLayout.structLayout(JAVA_INT.withName("Flags"),
        JAVA_INT.withName("Type"), ADDRESS.withName("TargetName"), ADDRESS.withName("Comment"),
        MemoryLayout.sequenceLayout(2, JAVA_INT).withName("LastWritten"), JAVA_INT.withName("CredentialBlobSize"),
        MemoryLayout.paddingLayout(4), ADDRESS.withName("CredentialBlob"), JAVA_INT.withName("Persist"),
        JAVA_INT.withName("AttributeCount"), ADDRESS.withName("Attributes"), ADDRESS.withName("TargetAlias"),
        ADDRESS.withName("UserName"));
    private static final StructLayout CALL_STATE = Linker.Option.captureStateLayout();

    private final String service;
    // where GetLastError lands in the call state; only Windows has it
    private final long lastError;
    private final MethodHandle write;
    private final MethodHandle read;
    private final MethodHandle delete;
    private final MethodHandle free;

    WindowsCredentials(String service) {
        this.service = service;
        Linker linker = Linker.nativeLinker();
        SymbolLookup advapi = SymbolLookup.libraryLookup("advapi32.dll", Arena.global());
        Linker.Option capture = Linker.Option.captureCallState("GetLastError");
        lastError = CALL_STATE.byteOffset(MemoryLayout.PathElement.groupElement("GetLastError"));
        write = linker.downcallHandle(advapi.findOrThrow("CredWriteW"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT), capture);
        read = linker.downcallHandle(advapi.findOrThrow("CredReadW"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS), capture);
        delete = linker.downcallHandle(advapi.findOrThrow("CredDeleteW"),
            FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT), capture);
        free = linker.downcallHandle(advapi.findOrThrow("CredFree"), FunctionDescriptor.ofVoid(ADDRESS));
    }

    private static long at(String field) {
        return CREDENTIAL.byteOffset(MemoryLayout.PathElement.groupElement(field));
    }

    @Override
    public synchronized String get(String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(CALL_STATE);
            MemorySegment target = target(arena, name);
            MemorySegment out = arena.allocate(ADDRESS);
            int ok = call(() -> (int) read.invokeExact(state, target, GENERIC, 0, out));
            if (ok == 0) {
                int error = state.get(JAVA_INT, lastError);
                if (error == NOT_FOUND) {
                    return null;
                }
                throw new IOException("Credential Manager could not read " + name + " (error " + error + ")");
            }
            MemorySegment found = out.get(ADDRESS, 0);
            try {
                MemorySegment cred = found.reinterpret(CREDENTIAL.byteSize());
                int size = cred.get(JAVA_INT, at("CredentialBlobSize"));
                MemorySegment blob = cred.get(ADDRESS, at("CredentialBlob")).reinterpret(size);
                return new String(blob.toArray(JAVA_BYTE), StandardCharsets.UTF_8);
            } finally {
                call(() -> {
                    free.invokeExact(found);
                    return null;
                });
            }
        }
    }

    @Override
    public synchronized void put(String name, String secret) throws IOException {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BLOB) {
            throw new IOException("a key longer than " + MAX_BLOB + " bytes does not fit in Credential Manager");
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment blob = arena.allocateFrom(JAVA_BYTE, bytes);
            Arrays.fill(bytes, (byte) 0);
            MemorySegment cred = arena.allocate(CREDENTIAL);
            cred.fill((byte) 0);
            cred.set(JAVA_INT, at("Type"), GENERIC);
            cred.set(ADDRESS, at("TargetName"), target(arena, name));
            cred.set(JAVA_INT, at("CredentialBlobSize"), (int) blob.byteSize());
            cred.set(ADDRESS, at("CredentialBlob"), blob);
            cred.set(JAVA_INT, at("Persist"), LOCAL_MACHINE);
            cred.set(ADDRESS, at("UserName"), arena.allocateFrom(name, StandardCharsets.UTF_16LE));
            MemorySegment state = arena.allocate(CALL_STATE);
            try {
                int ok = call(() -> (int) write.invokeExact(state, cred, 0));
                if (ok == 0) {
                    throw new IOException("Credential Manager could not save " + name + " (error "
                        + state.get(JAVA_INT, lastError) + ")");
                }
            } finally {
                blob.fill((byte) 0);
            }
        }
    }

    @Override
    public synchronized void remove(String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment state = arena.allocate(CALL_STATE);
            MemorySegment target = target(arena, name);
            int ok = call(() -> (int) delete.invokeExact(state, target, GENERIC, 0));
            int error = state.get(JAVA_INT, lastError);
            if (ok == 0 && error != NOT_FOUND) {
                throw new IOException("Credential Manager could not remove " + name + " (error " + error + ")");
            }
        }
    }

    @Override
    public String where() {
        return "Windows Credential Manager";
    }

    private MemorySegment target(Arena arena, String name) {
        return arena.allocateFrom(service + "/" + name, StandardCharsets.UTF_16LE);
    }
}
