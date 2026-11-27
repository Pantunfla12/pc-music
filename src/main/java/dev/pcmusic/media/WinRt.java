package dev.pcmusic.media;

import java.io.ByteArrayOutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Minimal Windows Runtime / COM interop built on the Java Foreign Function & Memory API.
 * <p>
 * Every COM object is a pointer whose first word points to a vtable; methods are called by index.
 * WinRT interfaces start with the 6 IInspectable slots (QueryInterface, AddRef, Release,
 * GetIids, GetRuntimeClassName, GetTrustLevel), so the first interface method is slot 6.
 * <p>
 * All calls must happen on a thread that called {@link #initThread()}.
 */
final class WinRt {
    private static final Linker LINKER = Linker.nativeLinker();

    // IUnknown / IInspectable slots
    static final int QUERY_INTERFACE = 0;
    static final int RELEASE = 2;

    // IAsyncInfo slots
    private static final int ASYNC_INFO_GET_STATUS = 7;
    // IAsyncOperation<T> slots
    private static final int ASYNC_OP_GET_RESULTS = 8;

    private static final int ASYNC_STARTED = 0;
    private static final int ASYNC_COMPLETED = 1;

    // IStream::Read (ISequentialStream, right after IUnknown)
    private static final int ISTREAM_READ = 3;

    static final UUID IID_IASYNC_INFO = UUID.fromString("00000036-0000-0000-c000-000000000046");
    static final UUID IID_ISTREAM = UUID.fromString("0000000c-0000-0000-c000-000000000046");

    // Generic vtable call shapes
    private static final MethodHandle CALL_PTR_OUT = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CALL_PTR_PTR_OUT = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    private static final MethodHandle CALL_INT_PTR_OUT = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
    private static final MethodHandle CALL_NO_ARGS = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS));
    private static final MethodHandle CALL_READ = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
    private static final MethodHandle CALL_INT_INT_PTR_OUT = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
    private static final MethodHandle CALL_PTR_INT_PTR_PTR_OUT = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
    private static final MethodHandle CALL_FLOAT_PTR = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_FLOAT, ADDRESS));
    private static final MethodHandle CALL_INT_PTR = downcall(FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));

    private static final MethodHandle RO_INITIALIZE;
    private static final MethodHandle RO_GET_ACTIVATION_FACTORY;
    private static final MethodHandle WINDOWS_CREATE_STRING;
    private static final MethodHandle WINDOWS_DELETE_STRING;
    private static final MethodHandle WINDOWS_GET_STRING_RAW_BUFFER;
    private static final MethodHandle CREATE_STREAM_OVER_RANDOM_ACCESS_STREAM;
    private static final MethodHandle CO_CREATE_INSTANCE;

    static {
        SymbolLookup combase = SymbolLookup.libraryLookup("combase.dll", Arena.global());
        SymbolLookup shcore = SymbolLookup.libraryLookup("shcore.dll", Arena.global());
        CO_CREATE_INSTANCE = bind(combase, "CoCreateInstance", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        RO_INITIALIZE = bind(combase, "RoInitialize", FunctionDescriptor.of(JAVA_INT, JAVA_INT));
        RO_GET_ACTIVATION_FACTORY = bind(combase, "RoGetActivationFactory", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        WINDOWS_CREATE_STRING = bind(combase, "WindowsCreateString", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        WINDOWS_DELETE_STRING = bind(combase, "WindowsDeleteString", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        WINDOWS_GET_STRING_RAW_BUFFER = bind(combase, "WindowsGetStringRawBuffer", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
        CREATE_STREAM_OVER_RANDOM_ACCESS_STREAM = bind(shcore, "CreateStreamOverRandomAccessStream", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
    }

    private WinRt() {
    }

    private static MethodHandle downcall(FunctionDescriptor descriptor) {
        return LINKER.downcallHandle(descriptor);
    }

    private static MethodHandle bind(SymbolLookup lookup, String name, FunctionDescriptor descriptor) {
        MemorySegment symbol = lookup.find(name).orElseThrow(() -> new IllegalStateException("Missing native symbol " + name));
        return LINKER.downcallHandle(symbol, descriptor);
    }

    /** Initializes the Windows Runtime in the multithreaded apartment for the calling thread. */
    static void initThread() {
        int hr = invokeInt(RO_INITIALIZE, 1 /* RO_INIT_MULTITHREADED */);
        // S_OK, S_FALSE (already initialized) and RPC_E_CHANGED_MODE are all usable for our purposes.
        if (hr < 0 && hr != 0x80010106) {
            throw new WinRtException("RoInitialize", hr);
        }
    }

    // ---------------------------------------------------------------- vtable helpers

    private static MemorySegment method(MemorySegment object, int slot) {
        MemorySegment vtable = object.reinterpret(ADDRESS.byteSize()).get(ADDRESS, 0)
                .reinterpret((slot + 1) * ADDRESS.byteSize());
        return vtable.getAtIndex(ADDRESS, slot);
    }

    /** Calls {@code HRESULT method(this, void** out)} and returns the out pointer (may be NULL). */
    static MemorySegment callForPointer(MemorySegment object, int slot, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CALL_PTR_OUT, method(object, slot), object, out), what);
            return out.get(ADDRESS, 0);
        }
    }

    /** Calls {@code HRESULT method(this, uint index, void** out)}. */
    static MemorySegment callForPointer(MemorySegment object, int slot, int index, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CALL_INT_PTR_OUT, method(object, slot), object, index, out), what);
            return out.get(ADDRESS, 0);
        }
    }

    /** Calls {@code HRESULT method(this, int32* out)}. */
    static int callForInt(MemorySegment object, int slot, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_INT);
            check(invokeInt(CALL_PTR_OUT, method(object, slot), object, out), what);
            return out.get(JAVA_INT, 0);
        }
    }

    /** Calls {@code HRESULT method(this, int64* out)} (TimeSpan / DateTime are int64 ticks). */
    static long callForLong(MemorySegment object, int slot, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_LONG);
            check(invokeInt(CALL_PTR_OUT, method(object, slot), object, out), what);
            return out.get(JAVA_LONG, 0);
        }
    }

    /** Calls {@code HRESULT method(this, float* out)}. */
    static float callForFloat(MemorySegment object, int slot, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(JAVA_FLOAT);
            check(invokeInt(CALL_PTR_OUT, method(object, slot), object, out), what);
            return out.get(JAVA_FLOAT, 0);
        }
    }

    /** Calls {@code HRESULT method(this, int a, int b, void** out)}. */
    static MemorySegment callForPointer(MemorySegment object, int slot, int a, int b, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CALL_INT_INT_PTR_OUT, method(object, slot), object, a, b, out), what);
            return out.get(ADDRESS, 0);
        }
    }

    /** Calls {@code HRESULT IMMDevice::Activate(this, REFIID, DWORD clsCtx, PROPVARIANT* params, void** out)}. */
    static MemorySegment activate(MemorySegment device, int slot, UUID iid, String what) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CALL_PTR_INT_PTR_PTR_OUT, method(device, slot), device, guid(arena, iid), CLSCTX_ALL,
                    MemorySegment.NULL, out), what);
            return out.get(ADDRESS, 0);
        }
    }

    /** Calls {@code HRESULT method(this, float value, LPCGUID eventContext = NULL)}. */
    static void callWithFloat(MemorySegment object, int slot, float value, String what) {
        check(invokeInt(CALL_FLOAT_PTR, method(object, slot), object, value, MemorySegment.NULL), what);
    }

    /** Calls {@code HRESULT method(this, BOOL value, LPCGUID eventContext = NULL)}. */
    static void callWithBool(MemorySegment object, int slot, boolean value, String what) {
        check(invokeInt(CALL_INT_PTR, method(object, slot), object, value ? 1 : 0, MemorySegment.NULL), what);
    }

    /** {@code CoCreateInstance} for in-process COM classes (COM must be initialised on this thread). */
    static MemorySegment createInstance(UUID clsid, UUID iid) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CO_CREATE_INSTANCE, guid(arena, clsid), MemorySegment.NULL, CLSCTX_ALL, guid(arena, iid), out),
                    "CoCreateInstance " + clsid);
            return out.get(ADDRESS, 0);
        }
    }

    private static final int CLSCTX_ALL = 0x17;

    /** Calls {@code HRESULT method(this, HSTRING* out)} and converts the result to a Java string. */
    static String callForString(MemorySegment object, int slot, String what) {
        MemorySegment hstring = callForPointer(object, slot, what);
        try {
            return readHString(hstring);
        } finally {
            if (!isNull(hstring)) {
                invokeInt(WINDOWS_DELETE_STRING, hstring);
            }
        }
    }

    static MemorySegment queryInterface(MemorySegment object, UUID iid) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CALL_PTR_PTR_OUT, method(object, QUERY_INTERFACE), object, guid(arena, iid), out), "QueryInterface " + iid);
            return out.get(ADDRESS, 0);
        }
    }

    static void release(MemorySegment object) {
        if (!isNull(object)) {
            invokeInt(CALL_NO_ARGS, method(object, RELEASE), object);
        }
    }

    static boolean isNull(MemorySegment pointer) {
        return pointer == null || pointer.address() == 0;
    }

    // ---------------------------------------------------------------- activation & async

    static MemorySegment activationFactory(String runtimeClass, UUID iid) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment name = createHString(arena, runtimeClass);
            try {
                MemorySegment out = arena.allocate(ADDRESS);
                check(invokeInt(RO_GET_ACTIVATION_FACTORY, name, guid(arena, iid), out), "RoGetActivationFactory " + runtimeClass);
                return out.get(ADDRESS, 0);
            } finally {
                invokeInt(WINDOWS_DELETE_STRING, name);
            }
        }
    }

    /**
     * Blocks until an {@code IAsyncOperation<T>} finishes and returns its result pointer.
     * Releases the operation. Returns NULL when the operation failed or timed out.
     */
    static MemorySegment await(MemorySegment operation, long timeoutMillis) {
        if (isNull(operation)) {
            return MemorySegment.NULL;
        }
        MemorySegment info = MemorySegment.NULL;
        try {
            info = queryInterface(operation, IID_IASYNC_INFO);
            long deadline = System.nanoTime() + timeoutMillis * 1_000_000L;
            int status;
            while ((status = callForInt(info, ASYNC_INFO_GET_STATUS, "IAsyncInfo.Status")) == ASYNC_STARTED) {
                if (System.nanoTime() > deadline) {
                    return MemorySegment.NULL;
                }
                Thread.sleep(2);
            }
            if (status != ASYNC_COMPLETED) {
                return MemorySegment.NULL;
            }
            return callForPointer(operation, ASYNC_OP_GET_RESULTS, "IAsyncOperation.GetResults");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return MemorySegment.NULL;
        } finally {
            release(info);
            release(operation);
        }
    }

    /** Fires an async operation without waiting for its result. */
    static void fireAndForget(MemorySegment operation) {
        release(operation);
    }

    // ---------------------------------------------------------------- streams

    /** Reads an {@code IRandomAccessStream} fully into memory (capped at {@code maxBytes}). */
    static byte[] readRandomAccessStream(MemorySegment randomAccessStream, int maxBytes) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment out = arena.allocate(ADDRESS);
            check(invokeInt(CREATE_STREAM_OVER_RANDOM_ACCESS_STREAM, randomAccessStream, guid(arena, IID_ISTREAM), out),
                    "CreateStreamOverRandomAccessStream");
            MemorySegment stream = out.get(ADDRESS, 0);
            try {
                MemorySegment buffer = arena.allocate(64 * 1024);
                MemorySegment read = arena.allocate(JAVA_INT);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                while (bytes.size() < maxBytes) {
                    int hr = invokeInt(CALL_READ, method(stream, ISTREAM_READ), stream, buffer, (int) buffer.byteSize(), read);
                    check(hr, "IStream.Read");
                    int count = read.get(JAVA_INT, 0);
                    if (count <= 0) {
                        break;
                    }
                    bytes.writeBytes(buffer.asSlice(0, count).toArray(ValueLayout.JAVA_BYTE));
                }
                return bytes.toByteArray();
            } finally {
                release(stream);
            }
        }
    }

    // ---------------------------------------------------------------- strings & guids

    private static MemorySegment createHString(Arena arena, String value) {
        MemorySegment chars = arena.allocateFrom(ValueLayout.JAVA_CHAR, value.toCharArray());
        MemorySegment out = arena.allocate(ADDRESS);
        check(invokeInt(WINDOWS_CREATE_STRING, chars, value.length(), out), "WindowsCreateString");
        return out.get(ADDRESS, 0);
    }

    private static String readHString(MemorySegment hstring) {
        if (isNull(hstring)) {
            return "";
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment length = arena.allocate(JAVA_INT);
            MemorySegment raw = invokeAddress(WINDOWS_GET_STRING_RAW_BUFFER, hstring, length);
            int chars = length.get(JAVA_INT, 0);
            if (isNull(raw) || chars <= 0) {
                return "";
            }
            byte[] utf16 = raw.reinterpret(chars * 2L).toArray(ValueLayout.JAVA_BYTE);
            return new String(utf16, StandardCharsets.UTF_16LE);
        }
    }

    private static MemorySegment guid(Arena arena, UUID uuid) {
        MemorySegment guid = arena.allocate(16);
        long msb = uuid.getMostSignificantBits();
        long lsb = uuid.getLeastSignificantBits();
        // GUID = { uint32 Data1; uint16 Data2; uint16 Data3; uint8 Data4[8] } in little-endian fields.
        guid.set(ValueLayout.JAVA_INT_UNALIGNED, 0, (int) (msb >>> 32));
        guid.set(ValueLayout.JAVA_SHORT_UNALIGNED, 4, (short) (msb >>> 16));
        guid.set(ValueLayout.JAVA_SHORT_UNALIGNED, 6, (short) msb);
        for (int i = 0; i < 8; i++) {
            guid.set(ValueLayout.JAVA_BYTE, 8 + i, (byte) (lsb >>> (56 - 8 * i)));
        }
        return guid;
    }

    // ---------------------------------------------------------------- invoke helpers

    private static void check(int hr, String what) {
        if (hr < 0) {
            throw new WinRtException(what, hr);
        }
    }

    private static int invokeInt(MethodHandle handle, Object... args) {
        try {
            return (int) handle.invokeWithArguments(args);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static MemorySegment invokeAddress(MethodHandle handle, Object... args) {
        try {
            return (MemorySegment) handle.invokeWithArguments(args);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    static final class WinRtException extends RuntimeException {
        WinRtException(String what, int hr) {
            super(what + " failed with HRESULT 0x" + Integer.toHexString(hr));
        }
    }
}
