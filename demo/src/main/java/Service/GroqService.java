package Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;

/**
 * AI service giữ tên GroqService để không đổi cấu trúc project/UI cũ.
 * Hỗ trợ: Gemini, Groq, OpenRouter + Auto fallback + cache + backoff 429.
 */
public class GroqService {

    private String providerMode = "Auto: Gemini -> Groq";
    private String groqModel = "llama-3.1-8b-instant";
    private String openRouterModel = "google/gemini-2.0-flash-001";
    private String geminiModel = "gemini-1.5-flash";

    private static final String EMBEDDED_GROQ_KEY = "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";
    private static final String EMBEDDED_GEMINI_KEY = "AIzaSyD7bb3xl93FYF7ohanaYPvfbzFvagRNXcc";

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    private static final Object RATE_LOCK = new Object();
    private static long lastCallAtMs = 0L;
    private static final long MIN_INTERVAL_MS = 3200L;
    private static final int MAX_RETRIES_PER_PROVIDER = 3;
    private static final int DEFAULT_MAX_TOKENS = 3072;

    private final String groqApiKey;
    private final String openRouterApiKey;
    private final String geminiApiKey;

    public GroqService(String userGroqKey) {
        this(userGroqKey, "", "", "Auto: Gemini -> Groq");
    }

    public GroqService(String userGroqKey, String userOpenRouterKey, String providerMode) {
        this(userGroqKey, userOpenRouterKey, "", providerMode);
    }

    public GroqService(String userGroqKey, String userOpenRouterKey, String userGeminiKey, String providerMode) {
        this.groqApiKey = resolveKey(userGroqKey, "groq.api.key", "GROQ_API_KEY", EMBEDDED_GROQ_KEY);
        this.openRouterApiKey = resolveKey(userOpenRouterKey, "openrouter.api.key", "OPENROUTER_API_KEY", "");
        this.geminiApiKey = resolveKey(userGeminiKey, "gemini.api.key", "GEMINI_API_KEY", EMBEDDED_GEMINI_KEY);
        setProviderMode(providerMode);
    }

    private String resolveKey(String userValue, String propertyName, String envName, String embeddedValue) {
        String k = userValue == null ? "" : userValue.trim();
        if (!k.isEmpty()) return k;
        String prop = System.getProperty(propertyName, "");
        if (prop != null && !prop.isBlank()) return prop.trim();
        String env = System.getenv(envName);
        if (env != null && !env.isBlank()) return env.trim();
        return embeddedValue == null ? "" : embeddedValue.trim();
    }

    public void setModel(String model) { setGroqModel(model); }
    public void setGroqModel(String model) { if (model != null && !model.isBlank()) this.groqModel = model.trim(); }
    public void setOpenRouterModel(String model) { if (model != null && !model.isBlank()) this.openRouterModel = model.trim(); }
    public void setGeminiModel(String model) { if (model != null && !model.isBlank()) this.geminiModel = model.trim(); }
    public void setProviderMode(String providerMode) { if (providerMode != null && !providerMode.isBlank()) this.providerMode = providerMode.trim(); }

    public String chat(String prompt) throws Exception { return chat(prompt, DEFAULT_MAX_TOKENS); }

    public String chat(String prompt, int maxTokens) throws Exception {
        if (prompt == null) prompt = "";
        maxTokens = Math.max(512, Math.min(maxTokens, 8192));

        List<ProviderConfig> providers = buildProviderOrder();
        if (providers.isEmpty()) {
            throw new IllegalStateException("Thiếu API key. Hãy nhập Gemini/Groq/OpenRouter key trong Hệ thống/API.");
        }

        IOException lastError = null;
        for (ProviderConfig provider : providers) {
            if (provider.apiKey == null || provider.apiKey.isBlank()) {
                lastError = new IOException(provider.name + " chưa có API key");
                continue;
            }
            try {
                return chatWithProvider(provider, prompt, maxTokens);
            } catch (IOException e) {
                lastError = e;
            }
        }
        throw new IOException("Tất cả provider AI đều lỗi hoặc bị rate limit. Chi tiết cuối: " +
                (lastError == null ? "unknown" : lastError.getMessage()));
    }

    private List<ProviderConfig> buildProviderOrder() {
        String m = providerMode == null ? "" : providerMode.toLowerCase(Locale.ROOT);
        List<ProviderConfig> list = new ArrayList<>();

        if (m.contains("gemini only")) {
            list.add(geminiProvider());
        } else if (m.contains("groq only")) {
            list.add(groqProvider());
        } else if (m.contains("openrouter only")) {
            list.add(openRouterProvider());
        } else if (m.contains("gemini") && m.contains("groq") && !m.contains("openrouter")) {
            if (m.indexOf("gemini") < m.indexOf("groq")) { list.add(geminiProvider()); list.add(groqProvider()); }
            else { list.add(groqProvider()); list.add(geminiProvider()); }
        } else if (m.contains("gemini") && m.contains("openrouter") && !m.contains("groq")) {
            if (m.indexOf("gemini") < m.indexOf("openrouter")) { list.add(geminiProvider()); list.add(openRouterProvider()); }
            else { list.add(openRouterProvider()); list.add(geminiProvider()); }
        } else if (m.contains("openrouter") && m.contains("groq") && !m.contains("gemini")) {
            if (m.indexOf("openrouter") < m.indexOf("groq")) { list.add(openRouterProvider()); list.add(groqProvider()); }
            else { list.add(groqProvider()); list.add(openRouterProvider()); }
        } else {
            // Mặc định mới: Gemini trước, Groq dự phòng, OpenRouter cuối nếu có key.
            list.add(geminiProvider());
            list.add(groqProvider());
            list.add(openRouterProvider());
        }
        return list;
    }

    private ProviderConfig groqProvider() {
        return new ProviderConfig("Groq", "openai", "https://api.groq.com/openai/v1/chat/completions", groqApiKey, groqModel);
    }
    private ProviderConfig openRouterProvider() {
        return new ProviderConfig("OpenRouter", "openai", "https://openrouter.ai/api/v1/chat/completions", openRouterApiKey, openRouterModel);
    }
    private ProviderConfig geminiProvider() {
        String model = geminiModel == null || geminiModel.isBlank() ? "gemini-1.5-flash" : geminiModel.trim();
        String url = "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent?key=" + geminiApiKey;
        return new ProviderConfig("Gemini", "gemini", url, geminiApiKey, model);
    }

    private String chatWithProvider(ProviderConfig provider, String prompt, int maxTokens) throws Exception {
        String cacheKey = sha256(provider.name + "\n" + provider.model + "\n" + maxTokens + "\n" + prompt);
        Path cacheFile = cacheDir(provider.name).resolve(cacheKey + ".txt");
        if (Files.exists(cacheFile)) {
            try {
                String cached = Files.readString(cacheFile, StandardCharsets.UTF_8);
                if (!cached.isBlank()) return cached;
            } catch (IOException ignored) {}
        }

        int delayMs = 3000;
        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_RETRIES_PER_PROVIDER; attempt++) {
            waitForTurn();
            HttpRequest request = buildRequest(provider, prompt, maxTokens);
            try {
                HttpResponse<String> resp = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int code = resp.statusCode();
                String body = resp.body() == null ? "" : resp.body();
                if (code == 200) {
                    String content = provider.kind.equals("gemini") ? extractGeminiContent(body) : extractAssistantContent(body);
                    if (content != null && !content.isBlank()) {
                        writeCache(cacheFile, content);
                        return content;
                    }
                    lastError = new IOException(provider.name + " API Error: response rỗng hoặc không parse được content");
                } else if (code == 429 || code == 408 || code >= 500) {
                    lastError = new IOException(extractErrorMessage(provider.name, code, body));
                    long serverDelay = retryAfterMillis(resp.headers().firstValue("Retry-After"));
                    long sleepMs = serverDelay > 0 ? serverDelay : delayMs;
                    Thread.sleep(sleepMs);
                    delayMs = Math.min(delayMs * 2, 45000);
                } else {
                    throw new IOException(extractErrorMessage(provider.name, code, body));
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            } catch (IOException e) {
                lastError = e;
                if (attempt == MAX_RETRIES_PER_PROVIDER) break;
                Thread.sleep(delayMs);
                delayMs = Math.min(delayMs * 2, 45000);
            }
        }
        throw new IOException(provider.name + " lỗi sau retry. Chi tiết: " +
                (lastError == null ? "unknown" : lastError.getMessage()));
    }

    private HttpRequest buildRequest(ProviderConfig provider, String prompt, int maxTokens) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(provider.url))
                .timeout(Duration.ofSeconds(150))
                .header("Content-Type", "application/json");
        if (provider.kind.equals("openai")) {
            builder.header("Authorization", "Bearer " + provider.apiKey);
            if (provider.name.equals("OpenRouter")) {
                builder.header("HTTP-Referer", "http://localhost/bt-java-demo");
                builder.header("X-Title", "BT_JAVA OJ Demo");
            }
            return builder.POST(HttpRequest.BodyPublishers.ofString(buildOpenAiBody(provider.model, prompt, maxTokens), StandardCharsets.UTF_8)).build();
        }
        return builder.POST(HttpRequest.BodyPublishers.ofString(buildGeminiBody(prompt, maxTokens), StandardCharsets.UTF_8)).build();
    }

    private static void waitForTurn() throws InterruptedException {
        synchronized (RATE_LOCK) {
            long now = System.currentTimeMillis();
            long wait = MIN_INTERVAL_MS - (now - lastCallAtMs);
            if (wait > 0) Thread.sleep(wait);
            lastCallAtMs = System.currentTimeMillis();
        }
    }

    private String buildOpenAiBody(String model, String prompt, int maxTokens) {
        return "{\"model\":\"" + escapeJson(model) + "\"," +
                "\"messages\":[{" +
                "\"role\":\"system\",\"content\":\"Trả lời đúng format người dùng yêu cầu. Không thêm giải thích ngoài format.\"" +
                "},{\"role\":\"user\",\"content\":\"" + escapeJson(prompt) + "\"}]," +
                "\"temperature\":0.1," +
                "\"max_tokens\":" + maxTokens + "}";
    }

    private String buildGeminiBody(String prompt, int maxTokens) {
        String full = "Trả lời đúng format người dùng yêu cầu. Không thêm giải thích ngoài format.\n\n" + prompt;
        return "{\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"" + escapeJson(full) + "\"}]}]," +
                "\"generationConfig\":{\"temperature\":0.1,\"maxOutputTokens\":" + maxTokens + "}}";
    }

    private String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private String extractAssistantContent(String json) { return extractStringAfterKey(json, "\"content\""); }
    private String extractGeminiContent(String json) { return extractStringAfterKey(json, "\"text\""); }

    private String extractStringAfterKey(String json, String key) {
        int idx = json.indexOf(key);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx);
        if (colon < 0) return null;
        int quote1 = json.indexOf('"', colon + 1);
        if (quote1 < 0) return null;
        StringBuilder sb = new StringBuilder();
        int i = quote1 + 1;
        while (i < json.length()) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char next = json.charAt(i + 1);
                switch (next) {
                    case 'n':  sb.append('\n');  i += 2; break;
                    case 'r':  sb.append('\r');  i += 2; break;
                    case 't':  sb.append('\t');  i += 2; break;
                    case 'b':  sb.append('\b');  i += 2; break;
                    case 'f':  sb.append('\f');  i += 2; break;
                    case '/':  sb.append('/');   i += 2; break;
                    case '"':  sb.append('"');   i += 2; break;
                    case '\\': sb.append('\\');  i += 2; break;
                    case 'u':
                        if (i + 5 < json.length()) {
                            try {
                                int cp = Integer.parseInt(json.substring(i + 2, i + 6), 16);
                                sb.append((char) cp);
                                i += 6;
                            } catch (NumberFormatException ex) { sb.append(next); i += 2; }
                        } else { sb.append(next); i += 2; }
                        break;
                    default: sb.append(next); i += 2; break;
                }
            } else if (c == '"') {
                break;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private String extractErrorMessage(String provider, int code, String body) {
        String msg = extractStringAfterKey(body, "\"message\"");
        if (msg == null || msg.isBlank()) msg = body.length() > 500 ? body.substring(0, 500) : body;
        return provider + " API Error " + code + ": " + msg;
    }

    private long retryAfterMillis(Optional<String> retryAfter) {
        if (retryAfter.isEmpty()) return -1;
        try {
            double sec = Double.parseDouble(retryAfter.get().trim());
            return Math.max(1000L, (long) (sec * 1000));
        } catch (NumberFormatException ignored) { return -1; }
    }

    private Path cacheDir(String providerName) throws IOException {
        Path dir = Paths.get(System.getProperty("user.home"), ".bt_java_cache", providerName.toLowerCase(Locale.ROOT));
        Files.createDirectories(dir);
        return dir;
    }

    private void writeCache(Path file, String content) {
        try {
            Files.writeString(file, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException ignored) {}
    }

    private String sha256(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : hash) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static class ProviderConfig {
        final String name;
        final String kind; // openai | gemini
        final String url;
        final String apiKey;
        final String model;
        ProviderConfig(String name, String kind, String url, String apiKey, String model) {
            this.name = name; this.kind = kind; this.url = url; this.apiKey = apiKey; this.model = model;
        }
    }
}
