package Model;

public class JudgeResult {
    public enum Status { AC, WA, TLE, CE, RE }

    private final Status status;
    private final long timeMs;
    private final String expected;
    private final String actual;

    public JudgeResult(Status status, long timeMs, String expected, String actual) {
        this.status   = status;
        this.timeMs   = timeMs;
        this.expected = expected;
        this.actual   = actual;
    }

    public Status getStatus()   { return status; }
    public long   getTimeMs()   { return timeMs; }
    public String getExpected() { return expected; }
    public String getActual()   { return actual; }
}
