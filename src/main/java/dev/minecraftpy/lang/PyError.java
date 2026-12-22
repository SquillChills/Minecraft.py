package dev.minecraftpy.lang;

/** An error raised while lexing, parsing or running a script. {@code type} is the Python-style class name. */
public final class PyError extends RuntimeException {
    public final String type;
    public final int line;

    public PyError(String type, String message, int line) {
        super(message, null, false, false);
        this.type = type;
        this.line = line;
    }

    public PyError withLine(int l) {
        return line > 0 ? this : new PyError(type, getMessage(), l);
    }

    @Override
    public String toString() {
        return (line > 0 ? "line " + line + ": " : "") + type + ": " + getMessage();
    }
}
