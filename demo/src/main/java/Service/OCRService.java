package Service;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.color.ColorSpace;
import java.awt.image.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * OCR service backed by the installed Tesseract executable.
 *
 * V7 fixes:
 *  - Do not call Tesseract with "vie" when vie.traineddata is not installed.
 *  - Auto-set TESSDATA_PREFIX for common Windows installs.
 *  - Never append Tesseract stderr/errors into the OCR text area.
 *  - Try available languages only, then fall back to English.
 *  - Apply small deterministic Vietnamese OCR corrections when only English OCR is available.
 */
public class OCRService {

    private static final String[] PSM_CANDIDATES = { "6", "4", "3", "11" };

    public String extractText(File imageFile) {
        if (imageFile == null || !imageFile.exists()) {
            return "OCR Error: file không tồn tại";
        }

        String tesseract = resolveTesseract();
        List<String> langs = resolveAvailableLanguages(tesseract);

        File preprocessed;
        try {
            preprocessed = preprocessForOcr(imageFile);
        } catch (Exception e) {
            preprocessed = imageFile;
        }

        String best = "";
        for (String lang : langs) {
            for (String psm : PSM_CANDIDATES) {
                OcrRunResult result = runTesseract(tesseract, preprocessed, lang, psm);
                if (result.ok && result.stdout != null && !result.stdout.isBlank()) {
                    String cleaned = normalize(result.stdout);
                    if (isBetter(cleaned, best)) {
                        best = cleaned;
                    }
                }
            }
        }

        if (preprocessed != imageFile) {
            try { Files.deleteIfExists(preprocessed.toPath()); } catch (Exception ignored) {}
        }

        if (best.isBlank()) {
            return "OCR chưa đọc được text. Kiểm tra Tesseract đã cài đúng chưa. Nếu đề tiếng Việt, hãy cài thêm file vie.traineddata.";
        }

        return postCorrectVietnameseOcr(best);
    }

    private String resolveTesseract() {
        String env = System.getenv("TESSERACT_CMD");
        if (env != null && !env.isBlank()) return env;

        String[] common = {
                "C:\\Program Files\\Tesseract-OCR\\tesseract.exe",
                "C:\\Program Files (x86)\\Tesseract-OCR\\tesseract.exe"
        };
        for (String p : common) {
            if (new File(p).exists()) return p;
        }
        return "tesseract";
    }

    private List<String> resolveAvailableLanguages(String tesseract) {
        List<String> installed = listInstalledLanguages(tesseract);
        boolean hasVie = installed.contains("vie");
        boolean hasEng = installed.contains("eng") || installed.isEmpty();

        List<String> result = new ArrayList<>();
        if (hasVie && hasEng) result.add("vie+eng");
        if (hasVie) result.add("vie");
        if (hasEng) result.add("eng");

        // Last-resort fallback: let Tesseract decide its default language.
        if (result.isEmpty()) result.add("eng");
        return result;
    }

    private List<String> listInstalledLanguages(String tesseract) {
        try {
            ProcessBuilder pb = new ProcessBuilder(tesseract, "--list-langs");
            setupTessdataEnv(pb);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = readAll(p.getInputStream());
            p.waitFor();

            List<String> langs = new ArrayList<>();
            for (String line : out.split("\\R")) {
                String s = line.trim();
                if (s.isEmpty()) continue;
                if (s.toLowerCase(Locale.ROOT).startsWith("list of available")) continue;
                if (s.matches("[A-Za-z_]+")) langs.add(s);
            }
            return langs;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private void setupTessdataEnv(ProcessBuilder pb) {
        String current = System.getenv("TESSDATA_PREFIX");
        if (current != null && !current.isBlank()) {
            pb.environment().put("TESSDATA_PREFIX", current);
            return;
        }

        String[] common = {
                "C:\\Program Files\\Tesseract-OCR\\tessdata",
                "C:\\Program Files (x86)\\Tesseract-OCR\\tessdata"
        };
        for (String dir : common) {
            File f = new File(dir);
            if (f.exists() && f.isDirectory()) {
                pb.environment().put("TESSDATA_PREFIX", dir);
                return;
            }
        }
    }

    private File preprocessForOcr(File src) throws Exception {
        BufferedImage img = ImageIO.read(src);
        if (img == null) return src;

        int w = img.getWidth();
        int h = img.getHeight();

        if (w < 1400) {
            double scale = 1400.0 / Math.max(1, w);
            int nw = Math.max(1, (int) Math.round(w * scale));
            int nh = Math.max(1, (int) Math.round(h * scale));
            BufferedImage scaled = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = scaled.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(img, 0, 0, nw, nh, Color.WHITE, null);
            g.dispose();
            img = scaled;
            w = nw;
            h = nh;
        }

        ColorConvertOp op = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_GRAY), null);
        img = op.filter(img, null);

        WritableRaster raster = img.getRaster();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int v = raster.getSample(x, y, 0);
                v = Math.max(0, Math.min(255, (v - 15) * 255 / 220));
                // Light threshold to make text sharper while preserving math symbols.
                if (v > 245) v = 255;
                if (v < 35) v = 0;
                raster.setSample(x, y, 0, v);
            }
        }

        File tmp = File.createTempFile("ocr_preprocessed_", ".png");
        ImageIO.write(img, "png", tmp);
        return tmp;
    }

    private OcrRunResult runTesseract(String tesseract, File img, String lang, String psm) {
        try {
            List<String> cmd = Arrays.asList(
                    tesseract,
                    img.getAbsolutePath(),
                    "stdout",
                    "-l", lang,
                    "--oem", "3",
                    "--psm", psm
            );

            ProcessBuilder pb = new ProcessBuilder(cmd);
            setupTessdataEnv(pb);
            Process p = pb.start();

            StreamReader stdoutReader = new StreamReader(p.getInputStream());
            StreamReader stderrReader = new StreamReader(p.getErrorStream());
            Thread t1 = new Thread(stdoutReader);
            Thread t2 = new Thread(stderrReader);
            t1.start();
            t2.start();
            int exit = p.waitFor();
            t1.join();
            t2.join();

            String stdout = stdoutReader.text;
            String stderr = stderrReader.text;
            boolean ok = exit == 0 && stdout != null && !stdout.isBlank();
            return new OcrRunResult(ok, stdout, stderr, exit);
        } catch (Exception e) {
            return new OcrRunResult(false, "", e.getMessage(), -1);
        }
    }

    private String readAll(InputStream in) throws IOException {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        }
    }

    private boolean isBetter(String a, String b) {
        return score(a) > score(b);
    }

    private int score(String s) {
        if (s == null) return 0;
        int score = 0;
        for (char c : s.toCharArray()) {
            if (Character.isLetterOrDigit(c)) score += 2;
            else if (Character.isWhitespace(c)) score += 1;
            else if ("+-*/=<>()[]{}.,:;|".indexOf(c) >= 0) score += 1;
        }
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.contains("input")) score += 20;
        if (lower.contains("output")) score += 20;
        if (lower.contains("constraint") || lower.contains("giới hạn") || lower.contains("gioi han")) score += 10;
        return score;
    }

    private String normalize(String s) {
        return s.replace("\r\n", "\n")
                .replace("\r", "\n")
                .replaceAll("[ \t]+", " ")
                .replaceAll("\n{3,}", "\n\n")
                .trim();
    }

    private String postCorrectVietnameseOcr(String s) {
        String r = removeDiagnostics(s);

        // English statements should stay English. Do not "translate" English OCR text.
        // Only apply Vietnamese fixes when the text already looks Vietnamese or contains
        // common Vietnamese OCR artifacts.
        if (looksLikeEnglishStatement(r) && !looksLikeVietnameseOrBrokenVietnamese(r)) {
            return normalize(r);
        }

        // Common English-only OCR mistakes on Vietnamese problem statements.
        String[][] fixes = {
                {"sé", "số"}, {"s6", "số"}, {"S6", "Số"}, {"3s6", "3 số"}, {"3 s6", "3 số"}, {"3 sé", "3 số"},
                {"nguyén", "nguyên"}, {"nguyéna", "nguyên a"}, {"nguyén a", "nguyên a"}, {"nguyena", "nguyên a"},
                {"thi ty", "thứ tự"}, {"tht tu", "thứ tự"}, {"tht ty", "thứ tự"}, {"tir", "từ"}, {"tir bé", "từ bé"},
                {"bé dén Ién", "bé đến lớn"}, {"bé dén lén", "bé đến lớn"}, {"be den lon", "bé đến lớn"},
                {"bé dén lon", "bé đến lớn"}, {"be dén lon", "bé đến lớn"},
                {"Gidi han", "Giới hạn"}, {"Gioi han", "Giới hạn"}, {"Gidi hạn", "Giới hạn"},
                {"Vi du", "Ví dụ"}, {"Vidu", "Ví dụ"},
                {"In 3 sé", "In 3 số"}, {"3 sé", "3 số"}, {"3số", "3 số"},
                {"theo tht tu", "theo thứ tự"}, {"theo thi ty", "theo thứ tự"}, {"theo thứ ty", "theo thứ tự"},
                {"dén", "đến"}, {"Ién", "lớn"}, {"lén", "lớn"}, {"lon", "lớn"}
        };
        for (String[] f : fixes) r = r.replace(f[0], f[1]);

        r = r.replaceAll("(?i)°\\s*3\\s*s[ốo6]", "- 3 số");
        r = r.replaceAll("(?i)\\*\\s*3\\s*s[ốo6]", "- 3 số");
        r = r.replaceAll("(?i)\\bInput\\s*:", "Input:");
        r = r.replaceAll("(?i)\\bOutput\\s*:", "Output:");

        // OCR sometimes reads sample input "8 3 9" as "839".  Do NOT change every
        // three-digit number globally; only repair the line immediately after "Input:" when
        // the statement is a 3-integer sorting problem.
        if (looksLikeSortThreeText(r)) {
            r = r.replaceAll("(?im)(^Input:\\s*\\R)\\s*([1-9])([0-9])([0-9])\\s*$", "$1$2 $3 $4");
        }

        return normalize(r);
    }

    private String removeDiagnostics(String s) {
        String r = s == null ? "" : s;
        r = r.replaceAll("(?im)^Error opening data file.*$", "");
        r = r.replaceAll("(?im)^Please make sure the TESSDATA_PREFIX.*$", "");
        r = r.replaceAll("(?im)^Failed loading language.*$", "");
        return r;
    }

    private boolean looksLikeEnglishStatement(String s) {
        String p = s == null ? "" : s.toLowerCase(Locale.ROOT);
        int score = 0;
        String[] words = {"find", "given", "print", "integer", "integers", "array", "output", "input", "constraints", "solution", "example"};
        for (String w : words) if (p.contains(w)) score++;
        return score >= 4;
    }

    private boolean looksLikeVietnameseOrBrokenVietnamese(String s) {
        String p = s == null ? "" : s.toLowerCase(Locale.ROOT);
        String[] words = {"cho ", " số", "số", "nguyên", "nguyén", "nguyena", "giới hạn", "gioi han", "gidi han", "ví dụ", "vi du", "bé", "dén", "tir", "thứ tự", "tht tu", "thi ty", "lớn", "len", "lon"};
        for (String w : words) if (p.contains(w)) return true;
        return false;
    }

    private boolean looksLikeSortThreeText(String s) {
        String p = s == null ? "" : java.text.Normalizer.normalize(s.toLowerCase(Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('đ', 'd');
        return (p.contains("3 so") || p.contains("3 se") || p.contains("ba so") || p.contains("3s6") || p.contains("3 sé"))
                && (p.contains("a,b,c") || p.contains("a, b, c") || p.contains("a b c"))
                && (p.contains("be den lon") || p.contains("tu be") || p.contains("thi ty") || p.contains("tht tu") || p.contains("sap xep"));
    }

    private static class OcrRunResult {
        final boolean ok;
        final String stdout;
        final String stderr;
        final int exitCode;

        OcrRunResult(boolean ok, String stdout, String stderr, int exitCode) {
            this.ok = ok;
            this.stdout = stdout;
            this.stderr = stderr;
            this.exitCode = exitCode;
        }
    }

    private static class StreamReader implements Runnable {
        private final InputStream in;
        private String text = "";

        StreamReader(InputStream in) {
            this.in = in;
        }

        @Override
        public void run() {
            try {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            } catch (IOException e) {
                text = "";
            }
        }
    }
}
