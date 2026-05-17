package Core;

import Model.JudgeResult;
import Model.JudgeResult.Status;

public class Judge {

    public static String normalize(String s) {
        if (s == null) return "";
        return s.replace("\r", "")
                .trim()
                .replaceAll("\\s+", " ");
    }

    /** Old API kept for compatibility. */
    public JudgeResult judge(String expected, String actual, long timeMs) {
        if ("__TLE__".equals(actual) || (actual != null && actual.startsWith("TLE:"))) {
            return new JudgeResult(Status.TLE, timeMs, normalize(expected), "");
        }
        if (actual != null && actual.startsWith("RE:")) {
            return new JudgeResult(Status.RE, timeMs, normalize(expected), normalize(actual));
        }
        String normExpected = normalize(expected);
        String normActual = normalize(actual);
        Status status = normExpected.equals(normActual) ? Status.AC : Status.WA;
        return new JudgeResult(status, timeMs, normExpected, normActual);
    }

    /** New API: preserves TLE/RE before comparing output. */
    public JudgeResult judge(String expected, RunResult result) {
        long t = result == null ? 0 : result.timeMs;
        String normExpected = normalize(expected);
        if (result == null) {
            return new JudgeResult(Status.RE, t, normExpected, "");
        }
        if ("TLE".equals(result.verdict)) {
            return new JudgeResult(Status.TLE, t, normExpected, "");
        }
        if (!"OK".equals(result.verdict)) {
            return new JudgeResult(Status.RE, t, normExpected, normalize(result.output));
        }
        String normActual = normalize(result.output);
        Status status = normExpected.equals(normActual) ? Status.AC : Status.WA;
        return new JudgeResult(status, t, normExpected, normActual);
    }
}
