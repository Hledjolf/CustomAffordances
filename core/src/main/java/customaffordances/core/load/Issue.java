package customaffordances.core.load;

/** A load problem in one file. An error stops that file (or that rule) loading; others load anyway. */
public final class Issue {
    public enum Level { ERROR, WARNING }

    public final Level level;
    public final String source;
    /** Where in the file: a JSON pointer such as {@code /outcomes/2/weight}, or empty for the whole file. */
    public final String where;
    public final String message;

    public Issue(Level level, String source, String where, String message) {
        this.level = level;
        this.source = source;
        this.where = where;
        this.message = message;
    }

    @Override
    public String toString() {
        return level + " " + source + (where.isEmpty() ? "" : " " + where) + ": " + message;
    }
}
