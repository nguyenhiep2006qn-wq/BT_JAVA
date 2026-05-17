package Core;

public class RunResult {
    public String verdict;   // OK, TLE, RE
    public String output;    // stdout/stderr merged output
    public int exitCode;
    public String error;
    public long timeMs;

    public boolean isOk() {
        return "OK".equals(verdict);
    }

    public boolean isTle() {
        return "TLE".equals(verdict);
    }

    public boolean isRe() {
        return "RE".equals(verdict);
    }
}
