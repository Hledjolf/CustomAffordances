package customaffordances.core.json;

/** A JSON text that can't be read, with the character offset where reading stopped (-1 when writing). */
public final class JsonException extends RuntimeException {
    private final int offset;

    public JsonException(String message, int offset) {
        super(offset >= 0 ? message + " (at character " + offset + ")" : message);
        this.offset = offset;
    }

    public int offset() {
        return offset;
    }
}
