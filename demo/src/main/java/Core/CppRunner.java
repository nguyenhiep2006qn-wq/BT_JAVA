package Core;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public class CppRunner {
    private static final int MAX_OUTPUT_CHARS = 1_000_000;

    public void compile(String srcPath, String exePath) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
                "g++", "-std=c++17", "-O2", srcPath, "-o", exePath
        );
        pb.redirectErrorStream(true);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        Process p = null;
        try {
            p = pb.start();
            Process proc = p;
            Future<String> outputFuture = pool.submit(() -> readLimited(proc.getInputStream(), MAX_OUTPUT_CHARS));

            boolean done = p.waitFor(20, TimeUnit.SECONDS);
            if (!done) {
                killProcessTree(p);
                throw new IOException("Compile Timeout");
            }

            String compilerOutput = "";
            try {
                compilerOutput = outputFuture.get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                outputFuture.cancel(true);
            }

            if (p.exitValue() != 0) {
                throw new IOException("Compile Error:\n" + compilerOutput);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (p != null) killProcessTree(p);
            throw new IOException("Compile Interrupted", e);
        } finally {
            pool.shutdownNow();
        }
    }

    public String run(String exePath, String input, long timeLimitMs) {
        RunResult rr = runDetailed(exePath, input, timeLimitMs);
        if ("TLE".equals(rr.verdict)) return "__TLE__";
        if ("RE".equals(rr.verdict)) return "RE: " + (rr.error == null ? "runtime error" : rr.error);
        return rr.output == null ? "" : rr.output;
    }

    public RunResult runDetailed(String exePath, String input, long timeLimitMs) {
        RunResult result = new RunResult();
        result.output = "";
        result.error = "";
        result.exitCode = -1;
        result.timeMs = 0;

        File exe = new File(exePath);
        if (!exe.exists()) {
            result.verdict = "RE";
            result.error = "executable not found";
            return result;
        }

        ExecutorService pool = Executors.newFixedThreadPool(2);
        Process p = null;
        Future<String> outputFuture = null;
        Future<?> inputFuture = null;
        long start = System.nanoTime();
        try {
            ProcessBuilder pb = new ProcessBuilder(exe.getAbsolutePath());
            pb.redirectErrorStream(true);
            p = pb.start();
            Process proc = p;

            outputFuture = pool.submit(() -> readLimited(proc.getInputStream(), MAX_OUTPUT_CHARS));
            inputFuture = pool.submit(() -> {
                try (BufferedWriter writer = new BufferedWriter(
                        new OutputStreamWriter(proc.getOutputStream(), StandardCharsets.UTF_8))) {
                    writer.write(input == null ? "" : input);
                    writer.flush();
                } catch (IOException ignored) {
                    // Program may exit early or may not consume all input. Verdict is decided below.
                }
            });

            boolean finished = p.waitFor(Math.max(1, timeLimitMs), TimeUnit.MILLISECONDS);
            result.timeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            if (!finished) {
                killProcessTree(p);
                result.verdict = "TLE";
                result.error = "exceeded " + timeLimitMs + " ms";
                if (inputFuture != null) inputFuture.cancel(true);
                if (outputFuture != null) outputFuture.cancel(true);
                return result;
            }

            result.exitCode = p.exitValue();
            if (inputFuture != null) {
                try { inputFuture.get(200, TimeUnit.MILLISECONDS); } catch (Exception ignored) { inputFuture.cancel(true); }
            }
            try {
                result.output = outputFuture == null ? "" : outputFuture.get(700, TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                if (outputFuture != null) outputFuture.cancel(true);
                result.output = "";
            }

            if (result.output != null && result.output.length() >= MAX_OUTPUT_CHARS) {
                result.verdict = "RE";
                result.error = "output limit exceeded";
                return result;
            }

            if (result.exitCode != 0) {
                result.verdict = "RE";
                result.error = "exit code " + result.exitCode;
            } else {
                result.verdict = "OK";
            }
            return result;
        } catch (Exception e) {
            result.timeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            result.verdict = "RE";
            result.error = e.getMessage();
            if (p != null) killProcessTree(p);
            if (inputFuture != null) inputFuture.cancel(true);
            if (outputFuture != null) outputFuture.cancel(true);
            return result;
        } finally {
            pool.shutdownNow();
        }
    }

    private static void killProcessTree(Process p) {
        try {
            long pid = p.pid();
            if (isWindows()) {
                new ProcessBuilder("taskkill", "/PID", String.valueOf(pid), "/T", "/F")
                        .redirectErrorStream(true)
                        .start()
                        .waitFor(1500, TimeUnit.MILLISECONDS);
            } else {
                p.toHandle().descendants().forEach(ph -> {
                    try { ph.destroyForcibly(); } catch (Exception ignored) {}
                });
                p.destroyForcibly();
            }
        } catch (Exception ignored) {
            try { p.destroyForcibly(); } catch (Exception ignored2) {}
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private static String readLimited(InputStream is, int maxChars) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (Reader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
            char[] buf = new char[4096];
            int n;
            while ((n = reader.read(buf)) != -1) {
                int remain = maxChars - sb.length();
                if (remain <= 0) break;
                sb.append(buf, 0, Math.min(n, remain));
                if (n > remain) break;
            }
        }
        return sb.toString();
    }
}
