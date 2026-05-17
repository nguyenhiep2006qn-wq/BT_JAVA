package View;

import Core.CppRunner;
import Core.Judge;
import Core.RunResult;
import Model.JudgeResult;
import Model.JudgeResult.Status;
import Model.Problem;
import Model.TestCase;
import Service.GroqService;
import Service.OCRService;
import Service.ProblemSplitter;

import javax.swing.*;
import javax.swing.border.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.regex.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class MainUI extends JFrame {
    private static final String USE_AC_OUTPUT_MARKER = "__USE_AC_OUTPUT__";
    private static final int LOG_PREVIEW_LIMIT = 1200;
    private static final int LOG_MAX_CHARS = 12000;
    private static final int AUTO_STRESS_MIN_CASES = 0; // V28: testcase-only, không auto-stress mặc định
    private static final int AUTO_STRESS_MAX_CASES = 0; // V28: judge phụ, tránh chạy lâu
    private static final int AC_PRECHECK_LIMIT = 5;
    private static final int BRUTE_VERIFY_LIMIT = 10;
    private static final DateTimeFormatter LOG_TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    // ── UI Components ──────────────────────────────────────────────────────
    private final JTextArea problemArea   = createTextArea(true);
    private final JTextArea imageTextArea = createTextArea(true);
    private final JTextArea analysisArea  = createTextArea(false);
    private final JTextArea testcaseArea  = createTextArea(true);
    private final JTextArea codeAcArea    = createTextArea(true);
    private final JTextArea codeWaArea    = createTextArea(true);
    private final JTextArea codeTleArea   = createTextArea(true);
    private final JTextArea resultArea    = createTextArea(false);
    private final JTextArea logArea       = createTextArea(false);

    private final DefaultTableModel resultTableModel = new DefaultTableModel(
            new Object[]{"#", "Loại test", "Verdict", "Runtime (ms)", "Memory", "Chi tiết"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable resultTable = new JTable(resultTableModel);
    private final JLabel resultSummaryLabel = new JLabel("Chưa đánh giá.");
    private final JProgressBar acProgress = new JProgressBar(0, 100);
    private final JProgressBar waProgress = new JProgressBar(0, 100);
    private final JProgressBar tleProgress = new JProgressBar(0, 100);

    private final JComboBox<Problem> problemCombo = new JComboBox<>();
    private List<Problem> currentProblems = new ArrayList<>();
    private final JLabel     imagePreview  = new JLabel("Chọn ảnh đề bài ở đây, OCR sẽ chạy và đổ nội dung sang khung bên trái.", SwingConstants.CENTER);
    private final JLabel     imagePathLabel = new JLabel("");

    private final JTextField apiKeyField  = new JTextField();
    private final JTextField openRouterKeyField = new JTextField();
    private final JTextField geminiKeyField = new JTextField();
    private final JComboBox<String> providerBox = new JComboBox<>(new String[]{
        "Auto: Gemini -> Groq",
        "Auto: Gemini -> OpenRouter",
        "Auto: Groq -> Gemini",
        "Auto: Groq -> OpenRouter",
        "Auto: OpenRouter -> Groq",
        "Gemini only",
        "Groq only",
        "OpenRouter only"
    });
    private final JComboBox<String> modelBox = new JComboBox<>(new String[]{
        "llama-3.1-8b-instant",
        "gemma2-9b-it",
        "llama-3.3-70b-versatile",
        "deepseek-r1-distill-llama-70b"
    });
    private final JComboBox<String> openRouterModelBox = new JComboBox<>(new String[]{
        "google/gemini-2.0-flash-001",
        "google/gemini-2.5-flash-lite",
        "meta-llama/llama-3.1-8b-instruct",
        "meta-llama/llama-3.3-70b-instruct",
        "mistralai/mistral-small",
        "qwen/qwen-2.5-coder-32b-instruct"
    });
    private final JComboBox<String> geminiModelBox = new JComboBox<>(new String[]{
        "gemini-1.5-flash",
        "gemini-1.5-flash-8b",
        "gemini-1.5-pro",
        "gemini-2.0-flash"
    });
    private final JCheckBox  retryBox         = new JCheckBox("Auto retry", true);
    private final JSpinner   testcaseSpinner  = new JSpinner(new SpinnerNumberModel(20, 1, 200, 1));

    // Chip labels in header
    private JLabel chipStatus, chipProblem, chipType, chipTopic, chipTestcase, chipMode;
    private JLabel statusBar;

    // Action buttons
    private JButton chooseImageBtn, clearImageBtn, ocrBtn, sampleBtn, clearAllBtn;
    private JButton analyzeBtn, testcaseBtn, codeBtn, judgeBtn, reportBtn, exportTestcaseBtn;
    private JButton codeAcBtn, codeWaBtn, codeTleBtn;
    private JButton applyCodeBtn, importAcBtn, importWaBtn, importTleBtn, applyTestcaseBtn;

    // State
    private File selectedImage;
    private BufferedImage previewImage;
    private final List<TestCase> generatedCases = new ArrayList<>();
    private String testcaseProblemKey = "";
    private String codeProblemKey = "";
    private String analysisProblemKey = "";

    private static class OracleVerification {
        boolean bruteAvailable;
        boolean acVerified;
        String bruteExe;
        String message = "";
        int checkedCases;
        int mismatches;
    }

    private static class AcPrecheck {
        boolean acceptable;
        String message = "";
        int okCount;
        int tleCount;
        int reCount;
        int checkedCount;
    }

    // ── Color palette (dark theme) ─────────────────────────────────────────
    private static final Color BG       = new Color(0x1e, 0x1e, 0x2e);
    private static final Color PANEL    = new Color(0x28, 0x28, 0x3c);
    private static final Color PANEL_2  = new Color(0x32, 0x32, 0x48);
    private static final Color ACCENT   = new Color(0x7c, 0xa1, 0xf0);
    private static final Color MUTED    = new Color(0x88, 0x88, 0xaa);
    private static final Color FG       = new Color(0xee, 0xee, 0xff);
    private static final Color GREEN    = new Color(0x50, 0xfa, 0x7b);
    private static final Color RED      = new Color(0xff, 0x55, 0x55);
    private static final Color YELLOW   = new Color(0xf1, 0xfa, 0x8c);
    private static final String DEFAULT_GROQ_KEY = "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";
    private static final String DEFAULT_GEMINI_KEY = "AIzaSyD7bb3xl93FYF7ohanaYPvfbzFvagRNXcc";
    private static final String DEFAULT_OPENROUTER_KEY = "";

    // ── Prompts ────────────────────────────────────────────────────────────

    /**
     * FIX: Added clearer instruction that OUTPUT must be computed correctly
     * from the INPUT, and that the AC code must handle ALL edge cases.
     * Added explicit note that WA code must produce wrong output on *some*
     * test cases (not just compile differently).
     */
    private static final String PROMPT_GENERATE_CODE =
        "Hãy sinh ba chương trình C++17 cho đề sau.\n" +
        "Trả lời đúng format duy nhất:\n" +
        "[AC]\n```cpp\n...\n```\n" +
        "[WA]\n```cpp\n...\n```\n" +
        "[TLE]\n```cpp\n...\n```\n\n" +
        "Quy tắc bắt buộc:\n" +
        "- AC: lời giải đúng hoàn toàn, biên dịch được với g++17, cho output CHÍNH XÁC với mọi testcase.\n" +
        "- Dùng long long cho mọi biến/tổng/DP/đáp án có thể vượt int.\n" +
        "- Nếu một biểu thức có thể là long long thì cả hai vế của std::max/std::min phải cùng kiểu;\n" +
        "  ưu tiên viết std::max<long long>(...) hoặc ép kiểu rõ ràng.\n" +
        "- Không để vector<int> chứa dữ liệu dùng trong phép cộng dồn/sum/DP nếu có nguy cơ tràn;\n" +
        "  dùng long long hoặc cast rõ ràng.\n" +
        "- Phải đọc và tôn trọng chính xác format input/output. Nếu đề có nhiều biến số nguyên\n" +
        "  trên một dòng, không được ghép chúng thành một số duy nhất.\n" +
        "- Không dùng đệ quy không cần thiết, không viết code thừa, không giải thích ngoài 3 phần trên.\n" +
        "- WA: phải biên dịch được và chạy được; cùng hướng giải với AC nhưng có đúng 1 lỗi tinh vi\n" +
        "  (off-by-one, sai điều kiện, sai khởi tạo, nhầm phép so sánh, sai thứ tự sắp xếp, v.v.).\n" +
        "  CODE WA PHẢI CHO KẾT QUẢ SAI (khác AC) TRÊN ÍT NHẤT MỘT TESTCASE — nếu không thì không\n" +
        "  phải WA thật sự.\n" +
        "- TLE: phải biên dịch được, cùng ý tưởng với AC nhưng cài đặt cố ý chậm rõ rệt,\n" +
        "  ưu tiên O(n^2) hoặc tệ hơn nếu có thể.\n" +
        "- Không được đổi format.\n\n" +
        "Đề bài:\n%s\n";

    private static final String PROMPT_GENERATE_BRUTE =
        "Hãy sinh một chương trình C++17 làm BRUTE FORCE / REFERENCE CHECKER cho đề sau.\n" +
        "Mục tiêu: đúng tuyệt đối cho testcase nhỏ, không cần tối ưu cho constraints lớn.\n" +
        "Trả lời đúng format duy nhất:\n" +
        "[BRUTE]\n```cpp\n...\n```\n\n" +
        "Quy tắc bắt buộc:\n" +
        "- Đọc đúng format input và in đúng format output như đề.\n" +
        "- Ưu tiên thuật toán đơn giản, vét cạn, mô phỏng trực tiếp, hoặc DP chậm nhưng dễ đúng.\n" +
        "- Dùng long long cho đếm, tổng, đáp án nếu có thể lớn.\n" +
        "- Không truy cập ngoài mảng, không while(true), không sinh dữ liệu ngẫu nhiên.\n" +
        "- Không giải thích ngoài khối [BRUTE].\n" +
        "- Brute dùng để so với AC trên nhiều test nhỏ; vì vậy tính đúng quan trọng hơn tốc độ.\n\n" +
        "Đề bài:\n%s\n";

    private static final String PROMPT_TESTCASE =
        "Hãy sinh đúng %d testcase mạnh cho đề sau.\n" +
        "Trả về đúng format:\n" +
        "===CASE===\nINPUT:\n...\nOUTPUT:\n...\n===END===\n\n" +
        "Yêu cầu bắt buộc:\n" +
        "- Ưu tiên sinh testcase ngắn-vừa nhưng thật sự đủ dữ liệu, KHÔNG sinh input bị rút gọn bằng dấu ... hoặc mô tả lặp lại.\n" +
        "- Nếu muốn bắt TLE, chọn n khoảng 350 đến 1200 cho thuật toán O(n^3), hoặc 3000 đến 8000 cho O(n^2); không cần dùng n cực lớn.\n" +
        "- TUYỆT ĐỐI KHÔNG được khai báo n lớn rồi chỉ liệt kê vài phần tử. Nếu dòng đầu là n thì INPUT phải có đúng n giá trị phía sau.\n" +
        "- TUYỆT ĐỐI không dùng dấu ba chấm, 'repeat', 'x 1000', hoặc mô tả thay cho dữ liệu thật.\n" +
        "- Nếu không thể liệt kê đủ testcase cực lớn trong câu trả lời, hãy chọn n nhỏ hơn nhưng vẫn đủ mạnh, ví dụ 300 đến 1200.\n" +
        "- Phải có ít nhất 2 testcase biên: nhỏ nhất, gần nhỏ nhất, hoặc giá trị âm/dương đặc biệt.\n" +
        "- Phải có ít nhất 2 testcase dễ sai dành cho lời giải WA.\n" +
        "- Tận dụng toàn bộ ràng buộc; không chỉ sinh ví dụ nhỏ.\n" +
        "- Mỗi testcase phải có INPUT và OUTPUT chuẩn, OUTPUT phải được tính ĐÚNG từ INPUT.\n" +
        "- Nếu input có nhiều biến số nguyên thì phải cách nhau bằng dấu cách.\n" +
        "- Không bao giờ gộp nhiều biến thành một số liền nhau.\n" +
        "- Ví dụ a, b, c = 8, 3, 9 thì INPUT phải là: 8 3 9, không phải 839.\n" +
        "- Không giải thích thêm ngoài format trên.\n\n" +
        "Đề bài:\n%s\n";

    private static final String PROMPT_ANALYZE =
        "Phân tích đề bài lập trình thi đấu dưới đây và trả về JSON với các trường:\n" +
        "- \"title\": tên bài\n" +
        "- \"type\": loại bài (ICPC/IOI)\n" +
        "- \"topic\": chủ đề (DP, Graph, Math, ...)\n" +
        "- \"summary\": tóm tắt ngắn gọn đề bài bằng tiếng Việt\n" +
        "- \"constraints\": ràng buộc quan trọng\n" +
        "- \"approach\": hướng giải AC\n\n" +
        "Đề bài:\n%s\n";

    private static final String PROMPT_REPAIR =
        "Hãy sửa đúng phần [%s] bên dưới để nó biên dịch được với g++17.\n" +
        "Chỉ trả lại đúng một khối [%s] chứa code C++17, không được trả lời thêm văn bản ngoài khối đó.\n\n" +
        "Lỗi biên dịch:\n%s\n\n" +
        "Code cần sửa:\n```cpp\n%s\n```\n\n" +
        "Đề bài:\n%s\n";

    private static final String PROMPT_REGENERATE_FAST_AC =
        "Code AC trước đó KHÔNG đạt precheck nên không được dùng làm oracle.\n" +
        "Hãy sinh lại duy nhất code AC C++17 tối ưu hơn cho đề.\n" +
        "Trả lời đúng format duy nhất:\n[AC]\n```cpp\n...\n```\n\n" +
        "Lý do precheck thất bại:\n%s\n\n" +
        "Code AC cũ:\n```cpp\n%s\n```\n\n" +
        "Yêu cầu bắt buộc:\n" +
        "- Phải đọc đúng input và in đúng output.\n" +
        "- Phải chạy nhanh trên testcase nhỏ/vừa, không được TLE trong 1500ms.\n" +
        "- Không dùng mảng quá lớn hoặc vòng lặp vô lý theo hằng số 50000 nếu đề không yêu cầu.\n" +
        "- Dùng long long/big integer khi cần, tránh tràn số.\n" +
        "- Không giải thích ngoài khối [AC].\n\n" +
        "Đề bài:\n%s\n";

    /**
     * FIX: Prompt for OCR cleanup — ask the AI to correct OCR artifacts in
     * Vietnamese competition problems (garbled diacritics, broken words).
     */
    private static final String PROMPT_OCR_CLEANUP =
        "Văn bản dưới đây được trích xuất bằng OCR từ ảnh đề bài lập trình thi đấu tiếng Việt.\n" +
        "OCR có thể bị lỗi dấu (ví dụ 'sé' → 'số', 'nguyén' → 'nguyên', 'tir' → 'từ', v.v.).\n" +
        "Hãy sửa lại cho đúng tiếng Việt chuẩn, giữ nguyên cấu trúc bài (Input/Output/Constraints/Ví dụ).\n" +
        "Chỉ trả về văn bản đã sửa, không giải thích.\n\n" +
        "Văn bản OCR:\n%s\n";

    // ── Constructor ────────────────────────────────────────────────────────

    public MainUI() {
        super("Test Case Generator — IOI / ICPC");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(1100, 700));
        setSize(1500, 860);
        setLocationRelativeTo(null);
        apiKeyField.setText(DEFAULT_GROQ_KEY);
        geminiKeyField.setText(DEFAULT_GEMINI_KEY);

        initTheme();
        setJMenuBar(buildMenuBar());
        setLayout(new BorderLayout());
        add(buildRoot(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
        bindActions();

        // Default placeholder texts
        imagePreview.setText("Chọn ảnh đề bài ở đây, OCR sẽ chạy và đổ nội dung sang khung bên trái.");
        analysisArea.setText("Chưa phân tích.");
        testcaseArea.setText("Chưa có testcase.");
        resultArea.setText("Chưa đánh giá. Bấm Chạy đánh giá ở tab 3 để phân loại từng testcase AC/WA/TLE.");

        // Load sample
        problemArea.setText(sampleProblem());
    }

    // ── Theme ──────────────────────────────────────────────────────────────

    private void initTheme() {
        try {
            UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());
        } catch (Exception ignored) {}
        UIManager.put("TabbedPane.background", PANEL);
        UIManager.put("TabbedPane.foreground", FG);
        UIManager.put("TabbedPane.selected", PANEL_2);
        UIManager.put("TabbedPane.contentAreaColor", PANEL);
        UIManager.put("Label.foreground", FG);
        UIManager.put("Menu.foreground", FG);
        UIManager.put("Menu.background", PANEL);
        UIManager.put("MenuItem.foreground", new Color(0x11, 0x11, 0x22));
        UIManager.put("MenuItem.background", Color.WHITE);
        UIManager.put("OptionPane.messageForeground", new Color(0x11, 0x11, 0x22));
        getContentPane().setBackground(BG);
    }

    // ── Layout builders ────────────────────────────────────────────────────

    private JComponent buildRoot() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBackground(BG);
        root.setBorder(new EmptyBorder(8, 8, 8, 8));
        root.add(buildHeader(), BorderLayout.NORTH);
        root.add(buildWorkspace(), BorderLayout.CENTER);
        return root;
    }

    private JComponent buildHeader() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        p.setBackground(PANEL);
        p.setBorder(darkBorder());

        // Tiêu đề
        JLabel title = new JLabel("Test Case Generator — IOI / ICPC");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        title.setForeground(FG);
        p.add(title);

        // ComboBox chọn bài
        JLabel lblBai = createLabel("Bài:");
        lblBai.setForeground(ACCENT);

        problemCombo.setPreferredSize(new Dimension(350, 32));
        problemCombo.setBackground(PANEL_2);
        problemCombo.setForeground(FG);
        problemCombo.setFont(new Font("SansSerif", Font.PLAIN, 13));

        p.add(lblBai);
        p.add(problemCombo);

        // Chips
        chipStatus   = createChip("Đang chờ", MUTED);
        chipProblem  = createChip("Chưa phân tích", MUTED);
        chipType     = createChip("ICPC", ACCENT);
        chipTopic    = createChip("No topic", MUTED);
        chipTestcase = createChip("0 testcase", MUTED);
        chipMode     = createChip("TESTCASE CLASSIFIER", GREEN);

        p.add(chipStatus);
        p.add(chipProblem);
        p.add(chipType);
        p.add(chipTopic);
        p.add(chipTestcase);
        p.add(chipMode);

        return p;
    }

    private JLabel createChip(String text, Color fg) {
        JLabel l = new JLabel(text);
        l.setForeground(fg);
        l.setFont(new Font("SansSerif", Font.BOLD, 12));
        l.setBorder(new EmptyBorder(2, 8, 2, 8));
        return l;
    }

    private JComponent buildWorkspace() {
        JTabbedPane mainTabs = new JTabbedPane();
        styleTabPane(mainTabs);
        mainTabs.addTab("1. Đề & OCR", buildProblemOcrTab());
        mainTabs.addTab("2. Sinh testcase", buildGenerateTab());
        mainTabs.addTab("3. Code & Đánh giá", buildJudgeTab());
        mainTabs.addTab("4. Log", scrollPane(logArea));
        return mainTabs;
    }

    private JComponent buildProblemOcrTab() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setDividerLocation(670);
        split.setResizeWeight(0.48);
        split.setBackground(BG);

        JPanel left = new JPanel(new BorderLayout(6, 6));
        left.setBackground(PANEL);
        left.setBorder(new EmptyBorder(6, 6, 6, 6));

        JSplitPane leftVertical = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        leftVertical.setResizeWeight(0.55);
        leftVertical.setDividerLocation(330);
        leftVertical.setBackground(BG);
        leftVertical.setTopComponent(wrapSingleArea("Đề bài / OCR text có thể sửa", problemArea));
        leftVertical.setBottomComponent(buildImagePreviewPanel());

        left.add(leftVertical, BorderLayout.CENTER);
        left.add(buildImageActionRow(), BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(6, 6));
        right.setBackground(PANEL);
        right.setBorder(new EmptyBorder(6, 6, 6, 6));
        right.add(wrapSingleArea("Phân tích đề", analysisArea), BorderLayout.CENTER);
        JPanel analysisSouth = new JPanel(new BorderLayout(6, 6));
        analysisSouth.setBackground(PANEL);
        JPanel ar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        ar.setBackground(PANEL);
        analyzeBtn = createButton("Phân tích đề");
        stylePrimaryButton(analyzeBtn, ACCENT);
        ar.add(analyzeBtn);
        ar.add(createSubLabel("OCR chỉ đọc text; đề English giữ nguyên, không tự dịch."));
        analysisSouth.add(ar, BorderLayout.NORTH);
        analysisSouth.add(buildSystemConfigPanel(), BorderLayout.CENTER);
        right.add(analysisSouth, BorderLayout.SOUTH);

        split.setLeftComponent(left);
        split.setRightComponent(right);
        return split;
    }

    private JComponent buildImagePreviewPanel() {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.setBackground(PANEL);
        imagePreview.setOpaque(true);
        imagePreview.setBackground(new Color(0xf7, 0xf7, 0xfa));
        imagePreview.setForeground(new Color(0x66, 0x66, 0x88));
        imagePreview.setHorizontalAlignment(SwingConstants.CENTER);
        imagePreview.setVerticalAlignment(SwingConstants.CENTER);
        imagePreview.setFont(new Font("SansSerif", Font.BOLD, 13));
        imagePreview.setBorder(new CompoundBorder(new LineBorder(new Color(0x7c, 0xa1, 0xf0), 1), new EmptyBorder(8, 8, 8, 8)));
        imagePreview.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { refreshImagePreview(); }
        });
        imagePathLabel.setForeground(MUTED);
        imagePathLabel.setFont(new Font("Monospaced", Font.PLAIN, 11));
        p.add(imagePreview, BorderLayout.CENTER);
        p.add(imagePathLabel, BorderLayout.SOUTH);
        p.setBorder(new TitledBorder(darkBorder(), "Preview ảnh đề", TitledBorder.LEFT, TitledBorder.TOP, new Font("SansSerif", Font.BOLD, 12), FG));
        return p;
    }

    private JComponent buildGenerateTab() {
        // V29: testcase là màn hình chính. Code AC/WA/TLE và Compile & Judge vẫn được giữ,
        // nhưng chuyển sang tab riêng để giao diện sinh testcase gọn và không chạy judge ngoài ý muốn.
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBackground(PANEL);
        root.setBorder(new EmptyBorder(8, 8, 8, 8));

        root.add(wrapSingleArea("Testcase sinh ra", testcaseArea), BorderLayout.CENTER);

        JPanel tcActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        tcActions.setBackground(PANEL);
        tcActions.add(createLabel("Số testcase"));
        styleSpinner(testcaseSpinner);
        testcaseSpinner.setPreferredSize(new Dimension(76, 30));
        tcActions.add(testcaseSpinner);

        testcaseBtn = createButton("Sinh testcase");
        applyTestcaseBtn = createButton("Áp dụng testcase sửa tay");
        exportTestcaseBtn = createButton("Xuất testcase");
        stylePrimaryButton(testcaseBtn, ACCENT);
        styleSecondaryButton(applyTestcaseBtn);
        styleSecondaryButton(exportTestcaseBtn);
        tcActions.add(testcaseBtn);
        tcActions.add(applyTestcaseBtn);
        tcActions.add(exportTestcaseBtn);

        JLabel tcHint = new JLabel("Tab 3 hiện bảng kết quả AC/WA/TLE; code chỉ nằm gọn bên trái để sửa/nhập khi cần.");
        tcHint.setForeground(MUTED);
        tcHint.setFont(new Font("SansSerif", Font.ITALIC, 12));
        tcActions.add(tcHint);
        root.add(tcActions, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildJudgeTab() {
        // V31: giữ code AC/WA/TLE để nhập/sửa khi cần, nhưng không chiếm phần bên phải.
        // Bên phải chỉ hiện bảng kết quả phân loại testcase AC/WA/TLE như màn hình judge.
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBackground(PANEL);
        root.setBorder(new EmptyBorder(8, 8, 8, 8));

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setResizeWeight(0.27);
        split.setDividerLocation(390);
        split.setBackground(BG);

        split.setLeftComponent(buildCompactCodePanel());
        split.setRightComponent(buildResultPanel());

        root.add(split, BorderLayout.CENTER);
        return root;
    }

    private JComponent buildCompactCodePanel() {
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.setBackground(PANEL);
        root.setBorder(new TitledBorder(darkBorder(), "Code mẫu / sửa tay", TitledBorder.LEFT, TitledBorder.TOP, new Font("SansSerif", Font.BOLD, 12), FG));

        JTabbedPane codeTabs = new JTabbedPane();
        styleTabPane(codeTabs);
        codeTabs.addTab("AC", scrollPane(codeAcArea));
        codeTabs.addTab("WA", scrollPane(codeWaArea));
        codeTabs.addTab("TLE", scrollPane(codeTleArea));
        root.add(codeTabs, BorderLayout.CENTER);

        JPanel actions = new JPanel(new GridLayout(0, 1, 6, 6));
        actions.setBackground(PANEL);
        codeAcBtn = createButton("Sinh AC");
        codeWaBtn = createButton("Sinh WA");
        codeTleBtn = createButton("Sinh TLE");
        codeBtn = createButton("Sinh cả 3");
        applyCodeBtn = createButton("Áp dụng code đang sửa");
        importAcBtn = createButton("Nhập AC từ file");
        importWaBtn = createButton("Nhập WA từ file");
        importTleBtn = createButton("Nhập TLE từ file");
        styleSecondaryButton(codeAcBtn);
        styleSecondaryButton(codeWaBtn);
        styleSecondaryButton(codeTleBtn);
        stylePrimaryButton(codeBtn, new Color(0xbd, 0x93, 0xf9));
        stylePrimaryButton(applyCodeBtn, ACCENT);
        styleSecondaryButton(importAcBtn);
        styleSecondaryButton(importWaBtn);
        styleSecondaryButton(importTleBtn);
        actions.add(codeBtn);
        actions.add(codeAcBtn);
        actions.add(codeWaBtn);
        actions.add(codeTleBtn);
        actions.add(applyCodeBtn);
        actions.add(importAcBtn);
        actions.add(importWaBtn);
        actions.add(importTleBtn);
        root.add(actions, BorderLayout.SOUTH);
        return root;
    }

    private JComponent buildResultPanel() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBackground(PANEL);
        root.setBorder(new TitledBorder(darkBorder(), "Đánh giá kết quả", TitledBorder.LEFT, TitledBorder.TOP, new Font("SansSerif", Font.BOLD, 12), FG));

        styleResultTable();
        JScrollPane tableScroll = new JScrollPane(resultTable);
        tableScroll.setBorder(new LineBorder(new Color(0x55, 0x55, 0x78)));
        tableScroll.getViewport().setBackground(PANEL_2);
        root.add(tableScroll, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(10, 8));
        bottom.setBackground(PANEL);
        bottom.setBorder(new CompoundBorder(new MatteBorder(1, 0, 0, 0, new Color(0x55, 0x55, 0x78)), new EmptyBorder(8, 0, 0, 0)));

        JPanel bars = new JPanel(new GridLayout(3, 1, 4, 4));
        bars.setBackground(PANEL);
        setupProgress(acProgress, GREEN, "AC");
        setupProgress(waProgress, RED, "WA");
        setupProgress(tleProgress, new Color(0xff, 0xb8, 0x6c), "TLE");
        bars.add(acProgress);
        bars.add(waProgress);
        bars.add(tleProgress);

        resultSummaryLabel.setForeground(FG);
        resultSummaryLabel.setFont(new Font("SansSerif", Font.BOLD, 13));
        resultSummaryLabel.setBorder(new EmptyBorder(0, 4, 0, 4));

        JPanel left = new JPanel(new BorderLayout(0, 6));
        left.setBackground(PANEL);
        left.setPreferredSize(new Dimension(340, 120));
        left.add(resultSummaryLabel, BorderLayout.NORTH);
        left.add(bars, BorderLayout.CENTER);

        JTextArea raw = resultArea;
        raw.setRows(6);
        raw.setFont(new Font("Monospaced", Font.PLAIN, 12));
        JScrollPane rawScroll = scrollPane(raw);
        rawScroll.setBorder(new TitledBorder(darkBorder(), "Log chạy", TitledBorder.LEFT, TitledBorder.TOP, new Font("SansSerif", Font.BOLD, 12), FG));

        bottom.add(left, BorderLayout.WEST);
        bottom.add(rawScroll, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 4));
        actions.setBackground(PANEL);
        reportBtn = createButton("Xuất báo cáo");
        judgeBtn = createButton("▶ Chạy đánh giá");
        styleSecondaryButton(reportBtn);
        stylePrimaryButton(judgeBtn, GREEN);
        actions.add(reportBtn);
        actions.add(judgeBtn);
        root.add(actions, BorderLayout.NORTH);
        return root;
    }

    private JComponent buildSystemConfigPanel() {
        JPanel cfg = new JPanel(new GridBagLayout());
        cfg.setBackground(PANEL);
        cfg.setBorder(new TitledBorder(darkBorder(), "Hệ thống / API", TitledBorder.LEFT, TitledBorder.TOP, new Font("SansSerif", Font.BOLD, 12), FG));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridy = 0;

        c.gridx = 0; c.weightx = 0; cfg.add(createLabel("Provider"), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 0.45; styleCombo(providerBox); cfg.add(providerBox, c); c.gridwidth = 1;
        c.gridx = 3; c.weightx = 0; cfg.add(createLabel("Gemini model"), c);
        c.gridx = 4; c.weightx = 0.25; styleCombo(geminiModelBox); cfg.add(geminiModelBox, c);
        c.gridx = 5; c.weightx = 0; cfg.add(retryBox, c);
        retryBox.setBackground(PANEL); retryBox.setForeground(MUTED);

        c.gridy = 1;
        c.gridx = 0; c.weightx = 0; cfg.add(createLabel("Gemini key"), c);
        c.gridx = 1; c.gridwidth = 5; c.weightx = 1; styleField(geminiKeyField); cfg.add(geminiKeyField, c); c.gridwidth = 1;

        c.gridy = 2;
        c.gridx = 0; c.weightx = 0; cfg.add(createLabel("Groq key"), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 0.5; styleField(apiKeyField); cfg.add(apiKeyField, c); c.gridwidth = 1;
        c.gridx = 3; c.weightx = 0; cfg.add(createLabel("Groq model"), c);
        c.gridx = 4; c.gridwidth = 2; c.weightx = 0.3; styleCombo(modelBox); cfg.add(modelBox, c); c.gridwidth = 1;

        c.gridy = 3;
        c.gridx = 0; c.weightx = 0; cfg.add(createLabel("OpenRouter key"), c);
        c.gridx = 1; c.gridwidth = 2; c.weightx = 0.5; styleField(openRouterKeyField); cfg.add(openRouterKeyField, c); c.gridwidth = 1;
        c.gridx = 3; c.weightx = 0; cfg.add(createLabel("OpenRouter model"), c);
        c.gridx = 4; c.gridwidth = 2; c.weightx = 0.3; styleCombo(openRouterModelBox); cfg.add(openRouterModelBox, c); c.gridwidth = 1;
        return cfg;
    }

    private JComponent buildImageTab() {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.setBackground(PANEL);
        styleTextArea(imageTextArea, false);
        imagePreview.setOpaque(true);
        imagePreview.setBackground(new Color(0xf7, 0xf7, 0xfa));
        imagePreview.setForeground(new Color(0x66, 0x66, 0x88));
        imagePreview.setHorizontalAlignment(SwingConstants.CENTER);
        imagePreview.setVerticalAlignment(SwingConstants.CENTER);
        imagePreview.setFont(new Font("SansSerif", Font.BOLD, 13));
        imagePreview.setBorder(new CompoundBorder(new LineBorder(new Color(0x7c, 0xa1, 0xf0), 1), new EmptyBorder(8, 8, 8, 8)));
        imagePreview.setPreferredSize(new Dimension(420, 330));
        imagePreview.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) {
                refreshImagePreview();
            }
        });

        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(PANEL);
        top.add(imagePreview, BorderLayout.CENTER);
        top.add(imagePathLabel, BorderLayout.SOUTH);
        imagePathLabel.setForeground(MUTED);
        imagePathLabel.setFont(new Font("Monospaced", Font.PLAIN, 11));

        p.add(top, BorderLayout.NORTH);
        p.add(scrollPane(imageTextArea), BorderLayout.CENTER);
        p.add(buildImageActionRow(), BorderLayout.SOUTH);
        return p;
    }

    private JComponent buildImageActionRow() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        p.setBackground(PANEL);
        chooseImageBtn = createButton("Chọn ảnh");
        clearImageBtn  = createButton("Xóa ảnh");
        ocrBtn         = createButton("Đọc ảnh");
        sampleBtn      = createButton("Bài mẫu");
        clearAllBtn    = createButton("Xóa hết");
        styleSecondaryButton(chooseImageBtn);
        styleSecondaryButton(clearImageBtn);
        stylePrimaryButton(ocrBtn, ACCENT);
        styleSecondaryButton(sampleBtn);
        styleSecondaryButton(clearAllBtn);
        p.add(chooseImageBtn); p.add(clearImageBtn);
        p.add(ocrBtn); p.add(sampleBtn); p.add(clearAllBtn);
        return p;
    }

    private JComponent buildCodeTab() {
        // Cho phép người dùng tự sửa/nhập code AC/WA/TLE, không chỉ xem code AI sinh.
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.setBackground(PANEL);

        JTabbedPane codeTabs = new JTabbedPane();
        styleTabPane(codeTabs);
        codeTabs.addTab("AC - Code đúng/sửa được", scrollPane(codeAcArea));
        codeTabs.addTab("WA - Code sai/sửa được", scrollPane(codeWaArea));
        codeTabs.addTab("TLE - Code chậm/sửa được", scrollPane(codeTleArea));

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        actions.setBackground(PANEL);
        applyCodeBtn = createButton("Áp dụng code đang sửa");
        importAcBtn = createButton("Nhập AC từ file");
        importWaBtn = createButton("Nhập WA từ file");
        importTleBtn = createButton("Nhập TLE từ file");
        stylePrimaryButton(applyCodeBtn, ACCENT);
        styleSecondaryButton(importAcBtn);
        styleSecondaryButton(importWaBtn);
        styleSecondaryButton(importTleBtn);
        actions.add(applyCodeBtn);
        actions.add(importAcBtn);
        actions.add(importWaBtn);
        actions.add(importTleBtn);
        JLabel hint = new JLabel("Có thể dán/sửa trực tiếp code C++17 rồi bấm Áp dụng trước khi Judge.");
        hint.setForeground(MUTED);
        hint.setFont(new Font("SansSerif", Font.ITALIC, 12));
        actions.add(hint);

        root.add(codeTabs, BorderLayout.CENTER);
        root.add(actions, BorderLayout.SOUTH);
        return root;
    }



    private JComponent buildResultTab() {
        return buildResultPanel();
    }

    private void styleResultTable() {
        resultTable.setRowHeight(30);
        resultTable.setFont(new Font("Monospaced", Font.PLAIN, 13));
        resultTable.setBackground(new Color(0x24, 0x2a, 0x3a));
        resultTable.setForeground(FG);
        resultTable.setGridColor(new Color(0x3e, 0x46, 0x60));
        resultTable.setSelectionBackground(new Color(0x1f, 0x54, 0x6d));
        resultTable.setSelectionForeground(Color.WHITE);
        resultTable.getTableHeader().setBackground(new Color(0x13, 0x22, 0x34));
        resultTable.getTableHeader().setForeground(new Color(0x22, 0xd3, 0xee));
        resultTable.getTableHeader().setFont(new Font("SansSerif", Font.BOLD, 13));
        resultTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        resultTable.getColumnModel().getColumn(0).setPreferredWidth(42);
        resultTable.getColumnModel().getColumn(1).setPreferredWidth(110);
        resultTable.getColumnModel().getColumn(2).setPreferredWidth(90);
        resultTable.getColumnModel().getColumn(3).setPreferredWidth(110);
        resultTable.getColumnModel().getColumn(4).setPreferredWidth(90);
        resultTable.getColumnModel().getColumn(5).setPreferredWidth(520);

        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                    boolean hasFocus, int row, int col) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, col);
                if (!isSelected) {
                    c.setBackground(row % 2 == 0 ? new Color(0x22, 0x28, 0x38) : new Color(0x1f, 0x25, 0x34));
                    c.setForeground(FG);
                }
                setHorizontalAlignment(col >= 2 && col <= 4 ? SwingConstants.CENTER : SwingConstants.LEFT);
                String txt = value == null ? "" : value.toString();
                if ("AC".equals(txt)) setForeground(GREEN);
                else if ("WA".equals(txt)) setForeground(RED);
                else if ("TLE".equals(txt)) setForeground(new Color(0xff, 0xb8, 0x6c));
                else if ("RE".equals(txt) || "CE".equals(txt)) setForeground(new Color(0xff, 0x88, 0x88));
                else if (!isSelected) setForeground(FG);
                return c;
            }
        };
        for (int i = 0; i < resultTable.getColumnCount(); i++) {
            resultTable.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }
    }

    private void setupProgress(JProgressBar bar, Color fg, String title) {
        bar.setStringPainted(true);
        bar.setForeground(fg);
        bar.setBackground(new Color(0x18, 0x1b, 0x2a));
        bar.setBorder(new LineBorder(new Color(0x44, 0x44, 0x66)));
        bar.setFont(new Font("SansSerif", Font.BOLD, 12));
        bar.setString(title + ": 0%");
    }

    private JComponent buildActionDock() {
        JPanel outer = new JPanel(new BorderLayout(8, 4));
        outer.setBackground(PANEL);
        outer.setBorder(darkBorder());

        // Row 1: analysis + testcase + code + judge buttons
        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        btnRow.setBackground(PANEL);

        analyzeBtn  = createButton("Phân tích");
        testcaseBtn = createButton("Sinh testcase");
        codeBtn     = createButton("Sinh CA/WA/TLE");
        judgeBtn    = createButton("Compile & Judge");
        reportBtn   = createButton("Xuất báo cáo");
        stylePrimaryButton(analyzeBtn,  ACCENT);
        stylePrimaryButton(testcaseBtn, ACCENT);
        stylePrimaryButton(codeBtn,     new Color(0xbd, 0x93, 0xf9));
        stylePrimaryButton(judgeBtn,    GREEN);
        styleSecondaryButton(reportBtn);

        btnRow.add(analyzeBtn);
        btnRow.add(createLabel("Testcase"));
        styleSpinner(testcaseSpinner);
        testcaseSpinner.setPreferredSize(new Dimension(58, 30));
        btnRow.add(testcaseSpinner);
        btnRow.add(testcaseBtn);
        btnRow.add(codeBtn);    btnRow.add(judgeBtn);
        btnRow.add(Box.createHorizontalStrut(12));
        btnRow.add(reportBtn);

        // Row 2: config
        JPanel cfgRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        cfgRow.setBackground(PANEL);

        cfgRow.add(createLabel("Provider"));
        styleCombo(providerBox);
        providerBox.setPreferredSize(new Dimension(200, 28));
        cfgRow.add(providerBox);

        cfgRow.add(createLabel("Gemini key"));
        styleField(geminiKeyField);
        geminiKeyField.setPreferredSize(new Dimension(220, 28));
        geminiKeyField.setToolTipText("Gemini API key. Mặc định dùng key đã nhúng hoặc biến môi trường GEMINI_API_KEY");
        cfgRow.add(geminiKeyField);

        cfgRow.add(createLabel("Groq key"));
        styleField(apiKeyField);
        apiKeyField.setPreferredSize(new Dimension(220, 28));
        apiKeyField.setToolTipText(
            "Groq API key. Nếu để trống, app dùng key đã nhúng hoặc biến môi trường GROQ_API_KEY");
        cfgRow.add(apiKeyField);

        cfgRow.add(createLabel("OpenRouter key"));
        styleField(openRouterKeyField);
        openRouterKeyField.setPreferredSize(new Dimension(220, 28));
        openRouterKeyField.setToolTipText(
            "OpenRouter API key. Nếu Groq bị 429, Auto mode sẽ chuyển sang OpenRouter nếu có key.");
        cfgRow.add(openRouterKeyField);

        cfgRow.add(createLabel("Gemini model"));
        styleCombo(geminiModelBox);
        geminiModelBox.setPreferredSize(new Dimension(150, 28));
        cfgRow.add(geminiModelBox);

        cfgRow.add(createLabel("Groq model"));
        styleField((JTextField)((JSpinner.DefaultEditor)testcaseSpinner.getEditor()).getTextField());
        styleCombo(modelBox);
        cfgRow.add(modelBox);

        cfgRow.add(createLabel("OpenRouter model"));
        styleCombo(openRouterModelBox);
        openRouterModelBox.setPreferredSize(new Dimension(200, 28));
        cfgRow.add(openRouterModelBox);

        cfgRow.add(retryBox);
        retryBox.setBackground(PANEL);
        retryBox.setForeground(MUTED);

        cfgRow.add(createSubLabel("Mẹo: mặc định dùng Gemini trước, Groq làm dự phòng khi Gemini lỗi/quota."));

        outer.add(btnRow, BorderLayout.NORTH);
        outer.add(cfgRow, BorderLayout.SOUTH);
        return outer;
    }

    private JComponent buildStatusBar() {
        statusBar = new JLabel(" Sẵn sàng");
        statusBar.setForeground(MUTED);
        statusBar.setFont(new Font("SansSerif", Font.PLAIN, 12));
        statusBar.setBorder(new EmptyBorder(3, 8, 3, 8));
        statusBar.setOpaque(true);
        statusBar.setBackground(new Color(0x14, 0x14, 0x22));
        return statusBar;
    }

    private JMenuBar buildMenuBar() {
        JMenuBar mb = new JMenuBar();
        mb.setBackground(PANEL);
        mb.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0x44, 0x44, 0x66)));

        JMenu system = new JMenu("Hệ thống");
        system.setForeground(FG);

        JMenuItem editKey = new JMenuItem("Sửa Groq API key");
        editKey.addActionListener(e -> {
            String current = apiKeyField.getText();
            String next = JOptionPane.showInputDialog(this,
                    "Nhập Groq API key mới:",
                    current == null || current.isBlank() ? DEFAULT_GROQ_KEY : current);
            if (next != null) {
                apiKeyField.setText(next.trim());
                JOptionPane.showMessageDialog(this, "Đã cập nhật Groq key cho phiên chạy hiện tại.");
            }
        });

        JMenuItem editGeminiKey = new JMenuItem("Sửa Gemini API key");
        editGeminiKey.addActionListener(e -> {
            String current = geminiKeyField.getText();
            String next = JOptionPane.showInputDialog(this,
                    "Nhập Gemini API key mới:",
                    current == null || current.isBlank() ? DEFAULT_GEMINI_KEY : current);
            if (next != null) {
                geminiKeyField.setText(next.trim());
                JOptionPane.showMessageDialog(this, "Đã cập nhật Gemini key cho phiên chạy hiện tại.");
            }
        });

        JMenuItem editOpenRouterKey = new JMenuItem("Sửa OpenRouter API key");
        editOpenRouterKey.addActionListener(e -> {
            String current = openRouterKeyField.getText();
            String next = JOptionPane.showInputDialog(this,
                    "Nhập OpenRouter API key mới:",
                    current == null ? "" : current);
            if (next != null) {
                openRouterKeyField.setText(next.trim());
                JOptionPane.showMessageDialog(this, "Đã cập nhật OpenRouter key cho phiên chạy hiện tại.");
            }
        });

        JMenuItem useAutoGeminiFirst = new JMenuItem("Chế độ Auto: Gemini -> Groq");
        useAutoGeminiFirst.addActionListener(e -> providerBox.setSelectedItem("Auto: Gemini -> Groq"));

        JMenuItem useAutoGroqGemini = new JMenuItem("Chế độ Auto: Groq -> Gemini");
        useAutoGroqGemini.addActionListener(e -> providerBox.setSelectedItem("Auto: Groq -> Gemini"));

        JMenuItem useGeminiOnly = new JMenuItem("Chỉ dùng Gemini");
        useGeminiOnly.addActionListener(e -> providerBox.setSelectedItem("Gemini only"));

        JMenuItem useAutoGroqFirst = new JMenuItem("Chế độ Auto: Groq -> OpenRouter");
        useAutoGroqFirst.addActionListener(e -> providerBox.setSelectedItem("Auto: Groq -> OpenRouter"));

        JMenuItem useAutoOpenRouterFirst = new JMenuItem("Chế độ Auto: OpenRouter -> Groq");
        useAutoOpenRouterFirst.addActionListener(e -> providerBox.setSelectedItem("Auto: OpenRouter -> Groq"));

        JMenuItem setTestCount = new JMenuItem("Đặt số testcase");
        setTestCount.addActionListener(e -> {
            String current = String.valueOf(testcaseSpinner.getValue());
            String next = JOptionPane.showInputDialog(this, "Nhập số testcase muốn sinh (1-50):", current);
            if (next != null) {
                try {
                    int value = Math.max(1, Math.min(50, Integer.parseInt(next.trim())));
                    testcaseSpinner.setValue(value);
                    chipTestcase.setText(value + " testcase");
                } catch (NumberFormatException ex) {
                    JOptionPane.showMessageDialog(this, "Số testcase không hợp lệ.", "Lỗi", JOptionPane.WARNING_MESSAGE);
                }
            }
        });

        JMenuItem resetKey = new JMenuItem("Dùng key mặc định trong code");
        resetKey.addActionListener(e -> {
            apiKeyField.setText(DEFAULT_GROQ_KEY);
            geminiKeyField.setText(DEFAULT_GEMINI_KEY);
            JOptionPane.showMessageDialog(this, "Đã nạp lại Gemini + Groq API key mặc định.");
        });

        JMenuItem clearKey = new JMenuItem("Xóa toàn bộ key khỏi ô nhập");
        clearKey.addActionListener(e -> {
            apiKeyField.setText("");
            openRouterKeyField.setText("");
            geminiKeyField.setText("");
        });

        system.add(editGeminiKey);
        system.add(editKey);
        system.add(editOpenRouterKey);
        system.addSeparator();
        system.add(useAutoGeminiFirst);
        system.add(useAutoGroqGemini);
        system.add(useGeminiOnly);
        system.add(useAutoGroqFirst);
        system.add(useAutoOpenRouterFirst);
        system.addSeparator();
        system.add(setTestCount);
        system.addSeparator();
        system.add(resetKey);
        system.add(clearKey);
        mb.add(system);

        JMenu menu = new JMenu("Trợ giúp");
        menu.setForeground(FG);
        JMenuItem help = new JMenuItem("Hướng dẫn");
        help.addActionListener(e -> JOptionPane.showMessageDialog(this,
            "1) Nhập đề vào tab Đề hoặc chọn ảnh → Đọc ảnh.\n" +
            "2) Bấm Phân tích nếu muốn AI nhận dạng dạng bài.\n" +
            "3) Chuyển tab Sinh testcase, chọn số lượng rồi bấm Sinh testcase.\n" +
            "4) Có thể sửa testcase trực tiếp, bấm Áp dụng testcase sửa tay hoặc Xuất testcase.\n" +
            "5) Code AC/WA/TLE và Compile & Judge vẫn giữ ở tab 3 để dùng khi cần.\n\n" +
            "Mặc định app ưu tiên sinh testcase; judge là tuỳ chọn và không tự chạy để tránh lâu.\n" +
            "Provider Auto sẽ tự đổi sang provider dự phòng nếu gặp 429/quota.",
            "Hướng dẫn", JOptionPane.INFORMATION_MESSAGE));
        menu.add(help);
        mb.add(menu);
        return mb;
    }

    // ── Action binding ─────────────────────────────────────────────────────

    private void bindActions() {

        // ====================== PROBLEM COMBOBOX ======================
        problemCombo.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value,
                                                          int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof Problem p) {
                    label.setText(p.getTitle());
                } else if (value != null) {
                    label.setText(value.toString());
                }
                return label;
            }
        });

        problemCombo.addActionListener(e -> {
            Problem selected = (Problem) problemCombo.getSelectedItem();
            if (selected != null) {
                problemArea.setText(selected.getBody());
                chipProblem.setText(selected.getTitle().length() > 30
                        ? selected.getTitle().substring(0, 27) + "..."
                        : selected.getTitle());
            }
        });

        // ====================== IMAGE ACTIONS ======================
        chooseImageBtn.addActionListener(e -> {
            File picked = openImageFileNative();
            if (picked != null) {
                selectedImage = picked;
                imagePathLabel.setText(selectedImage.getAbsolutePath());
                loadPreviewImage(selectedImage);
                setStatus("Đã chọn ảnh: " + selectedImage.getName());
            }
        });

        clearImageBtn.addActionListener(e -> {
            selectedImage = null;
            previewImage = null;
            imagePreview.setIcon(null);
            imagePreview.setText("Chọn ảnh đề bài ở đây...");
            imagePathLabel.setText("");
            imageTextArea.setText("");
        });

        // ====================== OCR BUTTON ======================
        ocrBtn.addActionListener(e -> {
            if (selectedImage == null) {
                JOptionPane.showMessageDialog(this, "Hãy chọn ảnh trước.", "OCR", JOptionPane.WARNING_MESSAGE);
                return;
            }

            setStatus("Đang OCR ảnh...");
            runTask(() -> {
                OCRService ocr = new OCRService();
                String raw = ocr.extractText(selectedImage);
                logPreview("OCR raw", raw, LOG_PREVIEW_LIMIT);

                // Tối ưu chống 429: OCR không tự gọi AI cleanup nữa.
                // Người dùng có thể bấm Phân tích/Sinh testcase sau khi kiểm tra lại text OCR.
                log("OCR cleanup skipped để tiết kiệm API/token và tránh 429.");
                return raw;
            }, text -> {
                imageTextArea.setText(text);

                // Tách nhiều bài
                ProblemSplitter splitter = new ProblemSplitter();
                currentProblems = splitter.split(text);

                problemCombo.removeAllItems();

                if (currentProblems.isEmpty() || currentProblems.size() == 1) {
                    Problem single = currentProblems.isEmpty()
                            ? new Problem("Toàn bộ đề", text)
                            : currentProblems.get(0);
                    problemCombo.addItem(single);
                    problemArea.setText(single.getBody());
                    chipProblem.setText(single.getTitle());
                } else {
                    for (Problem p : currentProblems) {
                        problemCombo.addItem(p);
                    }
                    Problem first = currentProblems.get(0);
                    problemArea.setText(first.getBody());
                    chipProblem.setText(first.getTitle());
                }

                setStatus("OCR hoàn tất. Tìm thấy " + currentProblems.size() + " bài.");
            });
        });

        // ====================== SAMPLE & CLEAR ======================
        sampleBtn.addActionListener(e -> {
            String sample = sampleProblem();
            problemArea.setText(sample);
            problemCombo.removeAllItems();
            problemCombo.addItem(new Problem("Bài mẫu (Kadane)", sample));
            chipProblem.setText("Bài mẫu");
        });

        clearAllBtn.addActionListener(e -> {
            problemArea.setText("");
            imageTextArea.setText("");
            analysisArea.setText("");
            testcaseArea.setText("");
            codeAcArea.setText("");
            codeWaArea.setText("");
            codeTleArea.setText("");
            resultArea.setText("");
            resultTableModel.setRowCount(0);
            resultSummaryLabel.setText("Chưa đánh giá.");
            setupProgress(acProgress, GREEN, "AC code pass");
            setupProgress(waProgress, RED, "WA bị bắt");
            setupProgress(tleProgress, new Color(0xff, 0xb8, 0x6c), "TLE bị bắt");
            logArea.setText("");

            generatedCases.clear();
            testcaseProblemKey = "";
            codeProblemKey = "";
            analysisProblemKey = "";
            currentProblems.clear();
            problemCombo.removeAllItems();

            setOverview("Đang chờ", "Chưa phân tích", "UNKNOWN", "No topic", 0, "TESTCASE CLASSIFIER");
            setStatus("Đã xóa tất cả");
        });

        // ====================== MAIN FUNCTION BUTTONS ======================
        analyzeBtn.addActionListener(e -> analyzeProblem());
        testcaseBtn.addActionListener(e -> generateTestcases());
        if (codeAcBtn != null) codeAcBtn.addActionListener(e -> generateSingleCode("AC"));
        if (codeWaBtn != null) codeWaBtn.addActionListener(e -> generateSingleCode("WA"));
        if (codeTleBtn != null) codeTleBtn.addActionListener(e -> generateSingleCode("TLE"));
        if (codeBtn != null) codeBtn.addActionListener(e -> generateCodes());
        if (applyCodeBtn != null) applyCodeBtn.addActionListener(e -> applyManualCode());
        if (importAcBtn != null) importAcBtn.addActionListener(e -> importCodeInto(codeAcArea, "AC"));
        if (importWaBtn != null) importWaBtn.addActionListener(e -> importCodeInto(codeWaArea, "WA"));
        if (importTleBtn != null) importTleBtn.addActionListener(e -> importCodeInto(codeTleArea, "TLE"));
        applyTestcaseBtn.addActionListener(e -> applyManualTestcases());
        if (judgeBtn != null) judgeBtn.addActionListener(e -> compileAndJudge());

        if (exportTestcaseBtn != null) exportTestcaseBtn.addActionListener(e -> {
            File saveFile = saveReportFileNative();
            if (saveFile != null) {
                try (PrintWriter pw = new PrintWriter(saveFile, StandardCharsets.UTF_8)) {
                    pw.println("=== ĐỀ BÀI ===\n" + problemArea.getText());
                    pw.println("\n=== PHÂN TÍCH ===\n" + analysisArea.getText());
                    pw.println("\n=== TESTCASE ===\n" + testcaseArea.getText());
                    setStatus("Đã xuất testcase: " + saveFile.getAbsolutePath());
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(this, "Lỗi xuất testcase: " + ex.getMessage());
                }
            }
        });

        if (reportBtn != null) reportBtn.addActionListener(e -> {
            File saveFile = saveReportFileNative();
            if (saveFile != null) {
                try (PrintWriter pw = new PrintWriter(saveFile, StandardCharsets.UTF_8)) {
                    pw.println("=== ĐỀ BÀI ===\n" + problemArea.getText());
                    pw.println("\n=== PHÂN TÍCH ===\n" + analysisArea.getText());
                    pw.println("\n=== TESTCASE ===\n" + testcaseArea.getText());
                    pw.println("\n=== CODE AC ===\n" + codeAcArea.getText());
                    pw.println("\n=== CODE WA ===\n" + codeWaArea.getText());
                    pw.println("\n=== CODE TLE ===\n" + codeTleArea.getText());
                    pw.println("\n=== KẾT QUẢ JUDGE ===\n" + resultArea.getText());
                    setStatus("Đã xuất báo cáo: " + saveFile.getAbsolutePath());
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(this, "Lỗi xuất báo cáo: " + ex.getMessage());
                }
            }
        });

        // Sync testcase count chip
        testcaseSpinner.addChangeListener(ev ->
                chipTestcase.setText(testcaseSpinner.getValue() + " testcase"));
    }


    private void applyManualCode() {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) {
            JOptionPane.showMessageDialog(this, "Hãy nhập/phân tích đề trước khi áp dụng code.");
            return;
        }
        codeProblemKey = problemKey(problem);
        setStatus("Đã áp dụng code AC/WA/TLE đang sửa cho đề hiện tại.");
        log("Manual code applied | acChars=" + codeAcArea.getText().length()
                + " | waChars=" + codeWaArea.getText().length()
                + " | tleChars=" + codeTleArea.getText().length());
    }

    private void importCodeInto(JTextArea target, String kind) {
        File file = openCodeFileNative();
        if (file == null) return;
        try {
            String code = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            target.setText(code);
            codeProblemKey = problemKey(problemArea.getText().trim());
            setStatus("Đã nhập code " + kind + " từ file: " + file.getName());
            log("Imported " + kind + " code | file=" + file.getName() + " | chars=" + code.length());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Lỗi đọc file code: " + ex.getMessage());
        }
    }

    private void applyManualTestcases() {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) {
            JOptionPane.showMessageDialog(this, "Hãy nhập đề trước khi áp dụng testcase.");
            return;
        }
        List<TestCase> parsed = sanitizeCases(parseCases(testcaseArea.getText()));
        if (parsed.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Không parse được testcase. Hãy dùng format ===CASE=== INPUT: OUTPUT: ===END===.");
            return;
        }
        generatedCases.clear();
        generatedCases.addAll(parsed);
        testcaseProblemKey = problemKey(problem);
        chipTestcase.setText(generatedCases.size() + " testcase");
        setStatus("Đã áp dụng " + generatedCases.size() + " testcase sửa tay cho đề hiện tại.");
        log("Manual testcases applied | count=" + generatedCases.size());
    }

    // ── Core actions ───────────────────────────────────────────────────────

    private void analyzeProblem() {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) {
            JOptionPane.showMessageDialog(this, "Hãy nhập đề hoặc OCR từ ảnh trước.");
            return;
        }
        setStatus("Đang phân tích đề...");
        runTask(() -> makeGroq().chat(String.format(PROMPT_ANALYZE, compactProblem(problem)), 1200),
            result -> {
                analysisArea.setText(result);
                analysisProblemKey = problemKey(problem);
                // Khi đổi đề/phân tích lại, không giữ testcase/code cũ để tránh trộn bài.
                generatedCases.clear();
                testcaseProblemKey = "";
                codeProblemKey = "";
                testcaseArea.setText("");
                codeAcArea.setText("");
                codeWaArea.setText("");
                codeTleArea.setText("");
                resultArea.setText("");
                resultTableModel.setRowCount(0);
                updateStatusFromAnalysis(result);
                setStatus("Phân tích hoàn tất. Đã xóa testcase cũ của đề trước.");
            });
    }

    private void generateTestcases() {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) { JOptionPane.showMessageDialog(this, "Hãy nhập đề trước."); return; }
        int n = (Integer) testcaseSpinner.getValue();
        setStatus("Đang sinh testcase...");
        runTask(() -> {
            List<TestCase> cases;

            // Các bài mẫu/phổ biến dùng generator nội bộ để luôn đủ đúng số lượng testcase.
            // Lý do: model nhỏ như llama-3.1-8b-instant thường chỉ trả lại ví dụ trong đề
            // hoặc sinh thiếu testcase so với số lượng người dùng chọn.
            if (isAscendingGardenProblem(problem)) {
                log("Nhận diện bài The Ascending Garden → dùng testcase nội bộ + oracle DP đã kiểm chứng.");
                cases = makeAscendingGardenCases(n);
            } else if (isMaxSubarrayProblem(problem)) {
                log("Nhận diện bài max subarray → dùng testcase nội bộ đã kiểm chứng.");
                cases = makeMaxSubarrayCases(n);
            } else if (isSortThreeIntegersProblem(problem)) {
                log("Nhận diện bài sắp xếp 3 số nguyên → dùng testcase nội bộ đã kiểm chứng.");
                cases = makeSortThreeIntegerCases(n);
            } else if (isLinearEquationProblem(problem)) {
                log("Nhận diện bài phương trình ax + b = 0 → dùng testcase nội bộ đã kiểm chứng.");
                cases = makeLinearEquationCases(n);
            } else {
                String prompt = String.format(PROMPT_TESTCASE, n, compactProblem(problem));
                String response = makeGroq().chat(prompt, 3072);
                logPreview("Testcase response", response, LOG_PREVIEW_LIMIT);
                cases = sanitizeCases(parseCases(response));
                int attempts = 0;
                while (cases.size() < n && retryBox.isSelected() && attempts < 2) {
                    attempts++;
                    String needPrompt = prompt + "\n\nLẦN TRƯỚC CHỈ CÓ " + cases.size() + "/" + n +
                            " testcase hợp lệ. Bây giờ hãy sinh lại ĐÚNG " + n +
                            " testcase theo format ===CASE===. Không viết code, không JSON, không markdown, không giải thích. " +
                            "Nếu đề có ví dụ thì không chỉ lặp lại ví dụ; phải sinh thêm case biên và case ngẫu nhiên hợp lệ.";
                    response = makeGroq().chat(needPrompt, 3072);
                    logPreview("Testcase retry " + attempts + " response", response, LOG_PREVIEW_LIMIT);
                    cases = sanitizeCases(parseCases(response));
                }

                if (cases.size() < n) {
                    log("AI chỉ sinh được " + cases.size() + "/" + n +
                            " testcase hợp lệ. App không tự bịa thêm testcase bằng AC oracle/judge để tránh output giả và chạy lâu.");
                }
            }

            if (cases.size() > n) {
                cases = new ArrayList<>(cases.subList(0, n));
            }
            generatedCases.clear();
            generatedCases.addAll(cases);
            return formatCaseOutput(problem, cases);
        }, result -> {
            testcaseArea.setText(result);
            testcaseProblemKey = problemKey(problem);
            chipTestcase.setText(generatedCases.size() + " testcase");
            setStatus("Sinh " + generatedCases.size() + " testcase xong.");
        });
    }

    private void generateSingleCode(String kind) {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) { JOptionPane.showMessageDialog(this, "Hãy nhập đề trước."); return; }
        setStatus("Đang sinh code " + kind + "...");
        runTask(() -> {
            String pack;
            if (isAscendingGardenProblem(problem)) pack = ascendingGardenCodePack();
            else if (isMaxSubarrayProblem(problem)) pack = maxSubarrayCodePack();
            else if (isSortThreeIntegersProblem(problem)) pack = sortThreeIntegerCodePack();
            else if (isLinearEquationProblem(problem)) pack = linearEquationCodePack();
            else pack = generateCodePackWithRepair(problem);
            return extractCodeBlock(pack, kind);
        }, code -> {
            if ("AC".equals(kind)) codeAcArea.setText(code);
            else if ("WA".equals(kind)) codeWaArea.setText(code);
            else if ("TLE".equals(kind)) codeTleArea.setText(code);
            codeProblemKey = problemKey(problem);
            setStatus("Sinh code " + kind + " hoàn tất.");
        });
    }

    private void generateCodes() {
        String problem = problemArea.getText().trim();
        if (problem.isBlank()) { JOptionPane.showMessageDialog(this, "Hãy nhập đề trước."); return; }
        setStatus("Đang sinh code...");
        runTask(() -> {
                if (isAscendingGardenProblem(problem)) {
                    log("Nhận diện bài The Ascending Garden → dùng code mẫu nội bộ AC/WA/TLE đã kiểm chứng.");
                    return ascendingGardenCodePack();
                }
                if (isMaxSubarrayProblem(problem)) {
                    log("Nhận diện bài max subarray → dùng code mẫu nội bộ AC/WA/TLE đã kiểm chứng.");
                    return maxSubarrayCodePack();
                }
                if (isSortThreeIntegersProblem(problem)) {
                    log("Nhận diện bài sắp xếp 3 số nguyên → dùng code mẫu nội bộ AC/WA/TLE đã kiểm chứng.");
                    return sortThreeIntegerCodePack();
                }
                if (isLinearEquationProblem(problem)) {
                    log("Nhận diện bài phương trình ax + b = 0 → dùng code mẫu nội bộ AC/WA/TLE đã kiểm chứng.");
                    return linearEquationCodePack();
                }
                return generateCodePackWithRepair(problem);
            },
            result -> {
                // Parse [AC], [WA], [TLE] blocks
                String ac  = extractCodeBlock(result, "AC");
                String wa  = extractCodeBlock(result, "WA");
                String tle = extractCodeBlock(result, "TLE");
                codeAcArea.setText(ac.isEmpty() ? result : ac);
                codeWaArea.setText(wa);
                codeTleArea.setText(tle);
                codeProblemKey = problemKey(problem);
                setStatus("Sinh code hoàn tất.");
            });
    }


    private String problemKey(String problem) {
        if (problem == null) return "";
        String norm = problem.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return Integer.toHexString(norm.hashCode()) + ":" + Math.min(norm.length(), 80) + ":" + (norm.length() > 80 ? norm.substring(0, 80) : norm);
    }

    private boolean outputEquals(String a, String b) {
        return normalizeOutputForCompare(a).equals(normalizeOutputForCompare(b));
    }

    private String normalizeOutputForCompare(String s) {
        if (s == null) return "";
        return s.replace("\r", "").trim().replaceAll("\\s+", " ");
    }

    private void compileAndJudge() {
        String problem = problemArea.getText().trim();
        String acCode  = codeAcArea.getText().trim();
        String waCode  = codeWaArea.getText().trim();
        String tleCode = codeTleArea.getText().trim();

        // Cho phép người dùng sửa testcase trực tiếp trong ô testcase.
        List<TestCase> parsedFromUi = sanitizeCases(parseCases(testcaseArea.getText()));
        if (!parsedFromUi.isEmpty()) {
            generatedCases.clear();
            generatedCases.addAll(parsedFromUi);
            testcaseProblemKey = problemKey(problem);
        }
        if (generatedCases.isEmpty()) { JOptionPane.showMessageDialog(this, "Hãy sinh hoặc nhập testcase trước."); return; }

        String curProblemKey = problemKey(problem);
        if (!curProblemKey.equals(testcaseProblemKey)) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "Testcase có thể thuộc đề cũ. Bạn có muốn áp dụng nội dung testcase hiện tại cho đề này và tiếp tục phân loại không?",
                    "Áp dụng testcase hiện tại", JOptionPane.YES_NO_OPTION);
            if (choice != JOptionPane.YES_OPTION) return;
            testcaseProblemKey = curProblemKey;
        }

        // Nếu là bài app nhận diện được mà người dùng chưa sinh code, tự nạp code mẫu nội bộ vào bộ nhớ ẩn.
        if (acCode.isBlank() && waCode.isBlank() && tleCode.isBlank()) {
            String pack = "";
            if (isAscendingGardenProblem(problem)) pack = ascendingGardenCodePack();
            else if (isMaxSubarrayProblem(problem)) pack = maxSubarrayCodePack();
            else if (isSortThreeIntegersProblem(problem)) pack = sortThreeIntegerCodePack();
            else if (isLinearEquationProblem(problem)) pack = linearEquationCodePack();
            if (!pack.isBlank()) {
                acCode = extractCodeBlock(pack, "AC");
                waCode = extractCodeBlock(pack, "WA");
                tleCode = extractCodeBlock(pack, "TLE");
                codeAcArea.setText(acCode);
                codeWaArea.setText(waCode);
                codeTleArea.setText(tleCode);
                codeProblemKey = curProblemKey;
            }
        }

        boolean hasAnyCode = !acCode.isBlank() || !waCode.isBlank() || !tleCode.isBlank();
        if (hasAnyCode && !curProblemKey.equals(codeProblemKey)) {
            int choice = JOptionPane.showConfirmDialog(this,
                    "Code kiểm thử có thể thuộc đề cũ hoặc vừa được nhập thủ công. Bạn có muốn áp dụng code hiện tại cho đề này và tiếp tục phân loại không?",
                    "Áp dụng code hiện tại", JOptionPane.YES_NO_OPTION);
            if (choice != JOptionPane.YES_OPTION) return;
            codeProblemKey = curProblemKey;
        }

        final String acCodeForJudge = acCode;
        final String waCodeForJudge = waCode;
        final String tleCodeForJudge = tleCode;

        setStatus("Đang compile & phân loại testcase...");
        runTask(() -> {
            long judgeStartedNs = System.nanoTime();
            CppRunner runner = new CppRunner();
            Judge judge = new Judge();
            StringBuilder sb = new StringBuilder();

            int total = generatedCases.size();
            int invalid = 0;
            int acPass = 0, acRunCount = 0;
            int waCaught = 0, tleCaught = 0;
            int caseAc = 0, caseWa = 0, caseTle = 0;
            long acMsSum = 0, waMsSum = 0, tleMsSum = 0;
            int waRunCount = 0, tleRunCount = 0;

            sb.append("Tổng testcase: ").append(total).append("\n");
            sb.append("Auto stress: đã tắt trong chế độ gọn, chỉ phân loại các testcase đang có.\n");
            sb.append("Chế độ: không hiện code, không dùng AC lỗi làm oracle, không dừng chỉ vì AC mẫu lỗi.\n");
            if (hasInternalOracle(problem)) {
                sb.append("Oracle: dùng oracle nội bộ của bài đã nhận diện.\n\n");
            } else {
                sb.append("Oracle: dùng OUTPUT có sẵn trong từng testcase làm đáp án tham chiếu.\n\n");
            }

            Path tmpDir = Files.createTempDirectory("judge_");
            String acExe  = tmpDir.resolve(osExeName("ac")).toString();
            String waExe  = tmpDir.resolve(osExeName("wa")).toString();
            String tleExe = tmpDir.resolve(osExeName("tle")).toString();

            long acTimeLimitMs = 1000;
            long timeLimitMs = acTimeLimitMs;

            boolean acOk = false;
            if (!acCodeForJudge.isBlank()) {
                try {
                    String acSrc = tmpDir.resolve("ac.cpp").toString();
                    Files.writeString(Path.of(acSrc), acCodeForJudge, StandardCharsets.UTF_8);
                    runner.compile(acSrc, acExe);
                    AcPrecheck precheck = precheckAcCandidate(runner, acExe, generatedCases, acTimeLimitMs);
                    acOk = true;
                    if (precheck.acceptable) {
                        sb.append("AC precheck: OK (").append(precheck.okCount).append("/").append(precheck.checkedCount).append(" case).\n");
                    } else {
                        sb.append("AC precheck cảnh báo: ").append(precheck.message)
                                .append(". App vẫn chạy AC trên từng testcase để hiện verdict thật.\n");
                    }
                } catch (Exception ce) {
                    sb.append("AC compile bỏ qua: ").append(firstLine(ce.getMessage()))
                            .append(". App vẫn tiếp tục phân loại bằng oracle/OUTPUT.\n");
                }
            } else {
                sb.append("AC code: chưa có, bỏ qua chạy AC.\n");
            }

            boolean waOk = false;
            if (!waCodeForJudge.isBlank()) {
                try {
                    String waSrc = tmpDir.resolve("wa.cpp").toString();
                    Files.writeString(Path.of(waSrc), waCodeForJudge, StandardCharsets.UTF_8);
                    runner.compile(waSrc, waExe);
                    waOk = true;
                    sb.append("WA code: compile OK.\n");
                } catch (Exception ce) {
                    sb.append("WA compile bỏ qua: ").append(firstLine(ce.getMessage())).append("\n");
                }
            } else {
                sb.append("WA code: chưa có, không kiểm tra WA.\n");
            }

            boolean tleOk = false;
            if (!tleCodeForJudge.isBlank()) {
                try {
                    String tleSrc = tmpDir.resolve("tle.cpp").toString();
                    Files.writeString(Path.of(tleSrc), tleCodeForJudge, StandardCharsets.UTF_8);
                    runner.compile(tleSrc, tleExe);
                    tleOk = true;
                    sb.append("TLE code: compile OK.\n");
                } catch (Exception ce) {
                    sb.append("TLE compile bỏ qua: ").append(firstLine(ce.getMessage())).append("\n");
                }
            } else {
                sb.append("TLE code: chưa có, không kiểm tra TLE.\n");
            }
            sb.append("\n");

            boolean fastTleMode = tleOk && isObviousInfiniteTleCode(tleCodeForJudge);
            if (fastTleMode) {
                sb.append("TLE fast mode: nhận diện vòng lặp vô hạn trong source, không chạy timeout từng case.\n\n");
            }

            for (int i = 0; i < total; i++) {
                TestCase tc = generatedCases.get(i);
                String input = tc.getInput();
                String expected = tc.getOutput();

                String validation = validateLikelyInput(input);
                if (validation != null) {
                    invalid++;
                    sb.append(String.format("[INVALID] Case %d: %s%n", i + 1, validation));
                    continue;
                }

                String reference = internalReferenceOutput(problem, input);
                String refSource = "internal";
                if (reference == null) {
                    refSource = "testcase-output";
                    if (USE_AC_OUTPUT_MARKER.equals(expected)) {
                        reference = null;
                    } else {
                        reference = expected == null ? "" : expected;
                    }
                }
                if (reference == null) {
                    invalid++;
                    sb.append(String.format("[INVALID] Case %d: chưa có OUTPUT tham chiếu hợp lệ.%n", i + 1));
                    continue;
                }

                // Nếu oracle nội bộ tính lại khác OUTPUT đang hiển thị thì sửa OUTPUT trong testcase.
                if ("internal".equals(refSource) && !outputEquals(expected, reference)) {
                    tc.setOutput(reference);
                }

                String acStatus = "-";
                long acTime = 0;
                if (acOk) {
                    RunResult acRun = runner.runDetailed(acExe, input, timeLimitMs);
                    acTime = acRun.timeMs;
                    acMsSum += acRun.timeMs;
                    acRunCount++;
                    if ("TLE".equals(acRun.verdict)) acStatus = "TLE";
                    else if ("RE".equals(acRun.verdict)) acStatus = "RE";
                    else {
                        JudgeResult ar = judge.judge(reference, acRun);
                        acStatus = ar.getStatus().name();
                        if (ar.getStatus() == Status.AC) acPass++;
                    }
                }

                String waStatus = "-";
                if (waOk) {
                    RunResult waRun = runner.runDetailed(waExe, input, timeLimitMs);
                    waMsSum += waRun.timeMs;
                    waRunCount++;
                    if ("TLE".equals(waRun.verdict)) {
                        waStatus = "TLE";
                    } else if ("RE".equals(waRun.verdict)) {
                        waStatus = "RE";
                    } else {
                        JudgeResult wr = judge.judge(reference, waRun);
                        waStatus = wr.getStatus() == Status.WA ? "WA" : "AC";
                    }
                    if ("WA".equals(waStatus) || "RE".equals(waStatus)) waCaught++;
                }

                String tleStatus = "-";
                if (tleOk) {
                    if (fastTleMode) {
                        tleStatus = "TLE";
                    } else {
                        RunResult tleRun = runner.runDetailed(tleExe, input, timeLimitMs);
                        tleMsSum += tleRun.timeMs;
                        tleRunCount++;
                        if ("TLE".equals(tleRun.verdict)) tleStatus = "TLE";
                        else if ("RE".equals(tleRun.verdict)) tleStatus = "RE";
                        else {
                            JudgeResult tr = judge.judge(reference, tleRun);
                            tleStatus = tr.getStatus().name();
                        }
                    }
                    if ("TLE".equals(tleStatus)) tleCaught++;
                }

                String conclusion;
                if (acOk) {
                    conclusion = acStatus;
                } else if (waOk) {
                    conclusion = waStatus;
                } else if (tleOk) {
                    conclusion = tleStatus;
                } else {
                    conclusion = "AC";
                }

                if ("TLE".equals(conclusion)) {
                    caseTle++;
                } else if ("WA".equals(conclusion) || "RE".equals(conclusion) || "CE".equals(conclusion)) {
                    conclusion = "WA";
                    caseWa++;
                } else {
                    conclusion = "AC";
                    caseAc++;
                }

                sb.append(String.format("[AC] Case %d: %s (%dms)  [WA] %s  [TLE] %s  [TYPE] %s  ref=%s%n",
                        i + 1, acStatus, acTime, waStatus, tleStatus, conclusion, refSource));
            }

            long judgeTotalMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - judgeStartedNs);
            sb.append("\nThời gian phân loại: ").append(formatDuration(judgeTotalMs))
                    .append(" | AC avg: ").append(avgMs(acMsSum, acRunCount)).append("ms")
                    .append(" | WA avg: ").append(avgMs(waMsSum, waRunCount)).append("ms")
                    .append(" | TLE avg: ").append(avgMs(tleMsSum, tleRunCount)).append("ms\n");
            sb.append("Case AC: ").append(caseAc).append("/").append(total - invalid).append("\n");
            sb.append("Case WA: ").append(caseWa).append("/").append(total - invalid).append("\n");
            sb.append("Case TLE: ").append(caseTle).append("/").append(total - invalid).append("\n");
            sb.append("AC pass: ").append(acPass).append("/").append(acRunCount).append("\n");
            sb.append("WA bị bắt: ").append(waCaught).append("/").append(total - invalid).append("\n");
            sb.append("TLE bị bắt: ").append(tleCaught).append("/").append(total - invalid).append("\n");
            if (invalid > 0) sb.append("Testcase invalid bị bỏ qua: ").append(invalid).append("\n");
            if (!waOk && !tleOk) {
                sb.append("\nGhi chú: chưa có code WA/TLE nên mọi testcase hợp lệ được gắn AC theo OUTPUT hiện có/oracle. Bấm Sinh cả 3 ẩn nếu muốn kiểm tra bắt WA/TLE.");
            }

            cleanupTmp(tmpDir);
            return sb.toString();
        }, result -> {
            showJudgeResult(result);
            testcaseArea.setText(previewLongText(formatCaseOutputWithJudge(problemArea.getText(), generatedCases, result), 60000));
            setStatus("Phân loại testcase xong.");
        });
    }



    private void showJudgeResult(String result) {
        resultArea.setText(result == null ? "" : result);
        resultTableModel.setRowCount(0);

        int total = 0, acPass = 0, waCaught = 0, tleCaught = 0;
        int caseAc = 0, caseWa = 0, caseTle = 0;
        Matcher mt = Pattern.compile("Tổng testcase:\\s*(\\d+)").matcher(result == null ? "" : result);
        if (mt.find()) total = Integer.parseInt(mt.group(1));

        Matcher mcAc = Pattern.compile("Case AC:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (mcAc.find()) caseAc = Integer.parseInt(mcAc.group(1));
        Matcher mcWa = Pattern.compile("Case WA:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (mcWa.find()) caseWa = Integer.parseInt(mcWa.group(1));
        Matcher mcTle = Pattern.compile("Case TLE:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (mcTle.find()) caseTle = Integer.parseInt(mcTle.group(1));

        Matcher ms = Pattern.compile("AC pass:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (ms.find()) acPass = Integer.parseInt(ms.group(1));
        Matcher mw = Pattern.compile("WA bị bắt:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (mw.find()) waCaught = Integer.parseInt(mw.group(1));
        Matcher ml = Pattern.compile("TLE bị bắt:\\s*(\\d+)/(\\d+)").matcher(result == null ? "" : result);
        if (ml.find()) tleCaught = Integer.parseInt(ml.group(1));

        Pattern linePattern = Pattern.compile("\\[AC\\] Case (\\d+):\\s*(\\w+|-)\\s*\\((\\d+)ms\\)\\s*\\[WA\\]\\s*(\\w+|-)\\s*\\[TLE\\]\\s*(\\w+|-)(?:\\s*\\[TYPE\\]\\s*(\\w+))?");
        Matcher m = linePattern.matcher(result == null ? "" : result);
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String ac = m.group(2);
            String runtime = m.group(3);
            String wa = m.group(4);
            String tle = m.group(5);
            String verdict = m.group(6);
            if (verdict == null || verdict.isBlank()) verdict = deriveCaseConclusion(ac, wa, tle);
            String testKind = classifyCase(idx, Math.max(1, total));
            String detail;
            if ("TLE".equals(verdict)) detail = "Vượt giới hạn thời gian trên testcase này.";
            else if ("WA".equals(verdict)) detail = "Sai output hoặc lỗi runtime trên testcase này.";
            else if ("AC".equals(verdict)) detail = "Code chạy đúng trên testcase này.";
            else detail = "Cần kiểm tra lại testcase hoặc code mẫu.";
            if (!"AC".equals(ac) && !"-".equals(ac)) {
                detail += " AC mẫu lỗi nhưng app vẫn dùng oracle/OUTPUT để phân loại.";
            }
            resultTableModel.addRow(new Object[]{idx, testKind, verdict, runtime, "N/A", detail});
        }

        int denom = Math.max(1, total);
        updateProgress(acProgress, GREEN, "Case AC", caseAc > 0 || caseWa > 0 || caseTle > 0 ? caseAc : acPass, denom);
        updateProgress(waProgress, RED, "Case WA", caseWa > 0 ? caseWa : waCaught, denom);
        updateProgress(tleProgress, new Color(0xff, 0xb8, 0x6c), "Case TLE", caseTle > 0 ? caseTle : tleCaught, denom);
        resultSummaryLabel.setText(String.format("Total: %d    AC: %d    WA: %d    TLE: %d", total, caseAc, caseWa, caseTle));
    }

    private String deriveCaseConclusion(String ac, String wa, String tle) {
        if ("TLE".equals(tle)) return "TLE";
        if ("WA".equals(wa) || "RE".equals(wa)) return "WA";
        return "AC";
    }

    private String findResultLine(String result, int idx) {
        if (result == null) return "";
        String marker = "[AC] Case " + idx + ":";
        int pos = result.indexOf(marker);
        if (pos < 0) return "";
        int end = result.indexOf('\n', pos);
        return end < 0 ? result.substring(pos) : result.substring(pos, end);
    }

    private String classifyCase(int idx, int total) {
        if (total <= 0) return "CASE";
        double r = idx / (double) total;
        if (r <= 0.25) return "EDGE";
        if (r <= 0.70) return "MEDIUM";
        return "LARGE";
    }

    private void updateProgress(JProgressBar bar, Color color, String title, int value, int total) {
        int pct = (int)Math.round(value * 100.0 / Math.max(1, total));
        bar.setForeground(color);
        bar.setValue(pct);
        bar.setString(title + ": " + value + "/" + total + "  (" + pct + "%)");
    }


    private boolean hasInternalOracle(String problem) {
        return isMaxSubarrayProblem(problem)
                || isSortThreeIntegersProblem(problem)
                || isLinearEquationProblem(problem)
                || isAscendingGardenProblem(problem);
    }

    private boolean isObviousInfiniteTleCode(String code) {
        if (code == null) return false;
        String compact = code.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
        return compact.contains("while(true)")
                || compact.contains("while(1)")
                || compact.contains("for(;;)")
                || compact.contains("while(1ll)");
    }

    private AcPrecheck precheckAcCandidate(CppRunner runner, String acExe, List<TestCase> cases, long timeLimitMs) {
        AcPrecheck pc = new AcPrecheck();
        pc.acceptable = false;
        if (cases == null || cases.isEmpty()) {
            pc.message = "chưa có testcase để precheck";
            return pc;
        }
        int limit = Math.min(AC_PRECHECK_LIMIT, cases.size());
        for (int i = 0; i < limit; i++) {
            TestCase tc = cases.get(i);
            String err = validateLikelyInput(tc.getInput());
            if (err != null) continue;
            pc.checkedCount++;
            RunResult r = runner.runDetailed(acExe, tc.getInput(), timeLimitMs);
            if ("OK".equals(r.verdict)) pc.okCount++;
            else if ("TLE".equals(r.verdict)) pc.tleCount++;
            else pc.reCount++;
        }
        if (pc.checkedCount == 0) {
            pc.message = "không có testcase hợp lệ để precheck";
            return pc;
        }
        if (pc.tleCount > 0 || pc.reCount > 0) {
            pc.message = "AC chạy lỗi ở precheck: OK=" + pc.okCount + "/" + pc.checkedCount
                    + ", TLE=" + pc.tleCount + ", RE=" + pc.reCount;
            return pc;
        }
        pc.acceptable = true;
        pc.message = "OK";
        return pc;
    }

    private String regenerateFastAc(String problem, String oldCode, String reason) throws Exception {
        String response = makeGroq().chat(
                String.format(PROMPT_REGENERATE_FAST_AC, reason, oldCode, compactProblem(problem)),
                4096
        );
        logPreview("Regenerate AC response", response, LOG_PREVIEW_LIMIT);
        String ac = extractCodeBlock(response, "AC");
        if (ac == null || ac.isBlank()) ac = extractFirstCppFence(response);
        return ac == null ? "" : ac.trim();
    }

    private OracleVerification buildBruteOracleVerification(String problem, CppRunner runner, Path tmpDir,
                                                            String acExe, List<TestCase> currentCases,
                                                            long timeLimitMs) {
        OracleVerification ov = new OracleVerification();
        ov.bruteAvailable = false;
        ov.acVerified = false;
        ov.message = "chưa tạo brute";

        try {
            if (isAscendingGardenProblem(problem)) {
                String bruteCode = ascendingGardenReferenceCode();
                Path bruteSrc = tmpDir.resolve("brute.cpp");
                String bruteExe = tmpDir.resolve(osExeName("brute")).toString();
                Files.writeString(bruteSrc, bruteCode, StandardCharsets.UTF_8);
                runner.compile(bruteSrc.toString(), bruteExe);
                ov.bruteAvailable = true;
                ov.bruteExe = bruteExe;
                ov.checkedCases = Math.min(BRUTE_VERIFY_LIMIT, buildVerificationCases(problem, currentCases, BRUTE_VERIFY_LIMIT).size());
                ov.mismatches = 0;
                ov.acVerified = true;
                ov.message = "internal reference DP cho The Ascending Garden";
                return ov;
            }

            String raw = makeGroq().chat(String.format(PROMPT_GENERATE_BRUTE, compactProblem(problem)), 3072);
            logPreview("Brute checker response", raw, LOG_PREVIEW_LIMIT);
            String bruteCode = extractCodeBlock(raw, "BRUTE");
            if (bruteCode == null || bruteCode.isBlank()) bruteCode = extractFirstCppFence(raw);
            if (bruteCode == null || bruteCode.isBlank()) {
                ov.message = "AI không trả code brute hợp lệ";
                return ov;
            }
            bruteCode = fixCommonCppCompileIssues(bruteCode);
            Path bruteSrc = tmpDir.resolve("brute.cpp");
            String bruteExe = tmpDir.resolve(osExeName("brute")).toString();
            Files.writeString(bruteSrc, bruteCode, StandardCharsets.UTF_8);
            try {
                runner.compile(bruteSrc.toString(), bruteExe);
            } catch (IOException ce) {
                ov.message = "brute compile error: " + firstLine(ce.getMessage());
                return ov;
            }

            ov.bruteAvailable = true;
            ov.bruteExe = bruteExe;

            List<TestCase> verifyCases = buildVerificationCases(problem, currentCases, BRUTE_VERIFY_LIMIT);
            int checked = 0;
            int mismatch = 0;
            for (TestCase tc : verifyCases) {
                String input = tc.getInput();
                if (validateLikelyInput(input) != null) continue;
                RunResult acRun = runner.runDetailed(acExe, input, Math.max(2000, timeLimitMs));
                RunResult brRun = runner.runDetailed(bruteExe, input, Math.max(3000, timeLimitMs * 2));
                if (!"OK".equals(acRun.verdict) || !"OK".equals(brRun.verdict)) continue;
                checked++;
                if (!outputEquals(acRun.output, brRun.output)) {
                    mismatch++;
                    if (mismatch <= 3) {
                        logPreview("AC != BRUTE trên test nhỏ",
                                "INPUT:\n" + input +
                                "\nAC:\n" + previewText(acRun.output, 600) +
                                "\nBRUTE:\n" + previewText(brRun.output, 600),
                                LOG_PREVIEW_LIMIT);
                    }
                }
            }
            ov.checkedCases = checked;
            ov.mismatches = mismatch;
            ov.acVerified = checked > 0 && mismatch == 0;
            ov.message = ov.acVerified ? "AC khớp brute" : "AC chưa được xác minh hoàn toàn";
            return ov;
        } catch (Exception e) {
            ov.message = e.getMessage() == null ? "lỗi không rõ" : e.getMessage();
            return ov;
        }
    }

    private List<TestCase> buildVerificationCases(String problem, List<TestCase> baseCases, int limit) {
        List<TestCase> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TestCase tc : baseCases) {
            if (out.size() >= limit / 2) break;
            String key = normalizeInputKey(tc.getInput());
            if (seen.add(key)) out.add(new TestCase(tc.getInput(), USE_AC_OUTPUT_MARKER));
        }
        for (TestCase tc : buildDiverseFallbackCases(problem, out, limit * 2)) {
            if (out.size() >= limit) break;
            String key = normalizeInputKey(tc.getInput());
            if (seen.add(key)) out.add(tc);
        }
        return out;
    }

    private String extractFirstCppFence(String text) {
        if (text == null) return "";
        Matcher m = Pattern.compile("(?s)```(?:cpp|c\\+\\+)?[ \\t]*\\r?\\n(.*?)\\r?\\n[ \\t]*```").matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private String firstLine(String s) {
        if (s == null) return "";
        int idx = s.indexOf('\n');
        return idx >= 0 ? s.substring(0, idx) : s;
    }

    private void logPreview(String title, String text, int maxChars) {
        if (text == null) {
            log(title + " | empty");
            return;
        }
        String oneLine = text.replace("\r", " ").replace("\n", " ").replaceAll("\\s+", " ").trim();
        if (oneLine.length() > 90) oneLine = oneLine.substring(0, 90) + "...";
        log(title + " | chars=" + text.length() + " | lines=" + countLines(text) + " | preview=\"" + hideSecrets(oneLine) + "\"");
    }

    private int countLines(String text) {
        if (text == null || text.isEmpty()) return 0;
        int c = 1;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') c++;
        return c;
    }

    private String hideSecrets(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)(gsk_[A-Za-z0-9_-]{12,}|AIza[0-9A-Za-z_-]{20,}|sk-[A-Za-z0-9_-]{12,})", "[API_KEY_HIDDEN]");
    }

    private String previewLongText(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return text.substring(0, maxChars)
                + "\n\n...[Preview đã rút gọn " + (text.length() - maxChars)
                + " ký tự để tránh chậm UI. Khi judge/xuất báo cáo vẫn dùng dữ liệu testcase đầy đủ trong bộ nhớ]...";
    }

    private String previewText(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return text.substring(0, maxChars) + "\n...[đã rút gọn " + (text.length() - maxChars) + " ký tự]...";
    }

    // ── Code generation with compile-error repair ──────────────────────────

    private String maxSubarrayCodePack() {
        return "[AC]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    ios::sync_with_stdio(false); cin.tie(nullptr);\n" +
            "    int n; if(!(cin>>n)) return 0;\n" +
            "    long long x, cur, best;\n" +
            "    cin >> x; cur = best = x;\n" +
            "    for(int i=1;i<n;i++){\n" +
            "        cin >> x;\n" +
            "        cur = max(x, cur + x);\n" +
            "        best = max(best, cur);\n" +
            "    }\n" +
            "    cout << best;\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n" +
            "[WA]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    ios::sync_with_stdio(false); cin.tie(nullptr);\n" +
            "    int n; if(!(cin>>n)) return 0;\n" +
            "    long long cur = 0, best = 0, x; // sai với mảng toàn âm\n" +
            "    for(int i=0;i<n;i++){\n" +
            "        cin >> x;\n" +
            "        cur = max(0LL, cur + x);\n" +
            "        best = max(best, cur);\n" +
            "    }\n" +
            "    cout << best;\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n" +
            "[TLE]\n```cpp\n" + universalTleCode().trim() + "\n```\n";
    }

    private String universalWrongCode() {
        return "#include <bits/stdc++.h>\n" +
               "using namespace std;\n" +
               "int main(){ ios::sync_with_stdio(false); cin.tie(nullptr); cout << \"__WRONG_ANSWER__\"; return 0; }\n";
    }

    private String universalTleCode() {
        return "#include <bits/stdc++.h>\n" +
               "using namespace std;\n" +
               "int main(){ ios::sync_with_stdio(false); cin.tie(nullptr); while(true){} return 0; }\n";
    }

    private String forceSafeWaTleForUnknown(String raw) {
        String ac = extractCodeBlock(raw, "AC");
        if (ac.isBlank()) ac = raw == null ? "" : raw.trim();
        return "[AC]\n```cpp\n" + ac.trim() + "\n```\n\n" +
               "[WA]\n```cpp\n" + universalWrongCode().trim() + "\n```\n\n" +
               "[TLE]\n```cpp\n" + universalTleCode().trim() + "\n```\n";
    }

    private String generateCodePackWithRepair(String problem) throws Exception {
        GroqService groq = makeGroq();
        String raw = groq.chat(String.format(PROMPT_GENERATE_CODE, compactProblem(problem)), 4096);
        logPreview("Code raw", raw, LOG_PREVIEW_LIMIT);

        // Fix common issues before attempting compile
        raw = fixCommonCppCompileIssues(raw);

        for (String part : new String[]{"AC", "WA", "TLE"}) {
            String code = extractCodeBlock(raw, part);
            if (code.isBlank()) continue;
            String err = tryCompile(code);
            if (err != null && retryBox.isSelected()) {
                log("Repair " + part + ": " + err);
                String repaired = groq.chat(
                    String.format(PROMPT_REPAIR, part, part, err, code, compactProblem(problem)), 2048);
                repaired = fixCommonCppCompileIssues(repaired);
                String repairedCode = extractCodeBlock(repaired, part);
                if (repairedCode.isBlank()) repairedCode = repaired;
                raw = replaceCodeBlock(raw, part, repairedCode);
            }
        }
        return forceSafeWaTleForUnknown(raw);
    }

    private String fixCommonCppCompileIssues(String code) {
        if (code == null) return "";
        // Replace common max/min type-conflict calls, but do not touch member calls
        // such as numeric_limits<int>::max().
        code = code.replaceAll(
            "(?<![A-Za-z0-9_:])(?:std::)?max\\s*\\(",
            "std::max<long long>(");
        code = code.replaceAll(
            "(?<![A-Za-z0-9_:])(?:std::)?min\\s*\\(",
            "std::min<long long>(");
        return code;
    }


    private String tryCompile(String code) {
        try {
            Path tmp = Files.createTempDirectory("compile_check_");
            Path src = tmp.resolve("test.cpp");
            Path exe = tmp.resolve("test");
            Files.writeString(src, code);
            try {
                new CppRunner().compile(src.toString(), exe.toString());
                return null; // OK
            } catch (IOException e) {
                return e.getMessage();
            } finally {
                Files.walk(tmp).sorted(Comparator.reverseOrder())
                    .forEach(p -> { try { Files.delete(p); } catch (Exception ignored) {} });
            }
        } catch (Exception e) {
            return null; // can't check, skip
        }
    }

    // ── Helpers ────────────────────────────────────────────────────────────


    /**
     * Native file chooser. Swing JFileChooser uses the old Metal UI when the
     * application runs with cross-platform LookAndFeel, so image/report dialogs
     * use AWT FileDialog to display the normal Windows file explorer.
     */
    private File openImageFileNative() {
        FileDialog dialog = new FileDialog(this, "Chọn ảnh đề bài", FileDialog.LOAD);
        dialog.setMultipleMode(false);
        dialog.setFilenameFilter((dir, name) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".png")
                    || lower.endsWith(".jpg")
                    || lower.endsWith(".jpeg")
                    || lower.endsWith(".bmp")
                    || lower.endsWith(".webp");
        });
        dialog.setVisible(true);

        String fileName = dialog.getFile();
        String directory = dialog.getDirectory();
        dialog.dispose();

        if (fileName == null || directory == null) return null;
        File selected = new File(directory, fileName);
        if (!isSupportedImageFile(selected)) {
            JOptionPane.showMessageDialog(
                    this,
                    "Chỉ hỗ trợ ảnh PNG, JPG, JPEG, BMP hoặc WEBP.",
                    "Sai định dạng ảnh",
                    JOptionPane.WARNING_MESSAGE
            );
            return null;
        }
        return selected;
    }


    private File openCodeFileNative() {
        FileDialog dialog = new FileDialog(this, "Chọn file code C++", FileDialog.LOAD);
        dialog.setMultipleMode(false);
        dialog.setFilenameFilter((dir, name) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".cpp") || lower.endsWith(".cc") || lower.endsWith(".cxx") || lower.endsWith(".txt");
        });
        dialog.setVisible(true);
        String fileName = dialog.getFile();
        String directory = dialog.getDirectory();
        dialog.dispose();
        if (fileName == null || directory == null) return null;
        return new File(directory, fileName);
    }

    private File saveReportFileNative() {
        FileDialog dialog = new FileDialog(this, "Lưu báo cáo", FileDialog.SAVE);
        dialog.setFile("report.txt");
        dialog.setVisible(true);

        String fileName = dialog.getFile();
        String directory = dialog.getDirectory();
        dialog.dispose();

        if (fileName == null || directory == null) return null;
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".txt")) {
            fileName += ".txt";
        }
        return new File(directory, fileName);
    }

    private boolean isSupportedImageFile(File file) {
        if (file == null) return false;
        String lower = file.getName().toLowerCase(Locale.ROOT);
        return lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".bmp")
                || lower.endsWith(".webp");
    }

    private String compactProblem(String problem) {
        if (problem == null) return "";
        String s = problem.replaceAll("[ \t]+", " ").replaceAll("\n{3,}", "\n\n").trim();
        // Giới hạn đề gửi lên AI để giảm token. Với OCR dài, vẫn giữ đầu/cuối vì thường chứa input/output/constraints.
        int max = 4500;
        if (s.length() <= max) return s;
        int head = 3000;
        int tail = 1200;
        return s.substring(0, head) + "\n\n...[đã rút gọn để tiết kiệm token]...\n\n" + s.substring(s.length() - tail);
    }

    private GroqService makeGroq() {
        GroqService g = new GroqService(
                apiKeyField.getText(),
                openRouterKeyField.getText(),
                geminiKeyField.getText(),
                (String) providerBox.getSelectedItem()
        );
        g.setGroqModel((String) modelBox.getSelectedItem());
        g.setOpenRouterModel((String) openRouterModelBox.getSelectedItem());
        g.setGeminiModel((String) geminiModelBox.getSelectedItem());
        return g;
    }

    private String osExeName(String base) {
        return System.getProperty("os.name", "").toLowerCase().contains("win") ? base + ".exe" : base;
    }

    private void cleanupTmp(Path tmpDir) {
        try {
            Files.walk(tmpDir).sorted(Comparator.reverseOrder())
                .forEach(p -> { try { Files.delete(p); } catch (Exception ignored) {} });
        } catch (Exception ignored) {}
    }

    private List<TestCase> sanitizeCases(List<TestCase> cases) {
        List<TestCase> ok = new ArrayList<>();
        Set<String> seenInputs = new LinkedHashSet<>();
        for (TestCase tc : cases) {
            String err = validateLikelyInput(tc.getInput());
            if (err != null) {
                logPreview("Bỏ testcase không hợp lệ: " + err, tc.getInput(), 500);
                continue;
            }
            String key = normalizeInputKey(tc.getInput());
            if (!seenInputs.add(key)) {
                logPreview("Bỏ testcase trùng INPUT", tc.getInput(), 500);
                continue;
            }
            ok.add(tc);
        }
        return ok;
    }

    private String normalizeInputKey(String input) {
        if (input == null) return "";
        return input.replace("\r", "").trim().replaceAll("\\s+", " ");
    }

    /**
     * Generic safety validator for common ICPC format: first token is n and the
     * rest of the input must contain at least n numbers. It prevents AI cases like
     * n=200000 but only 20 values, which makes programs block or fake TLE/WA.
     */
    private String validateLikelyInput(String input) {
        if (input == null || input.trim().isEmpty()) return "input rỗng";
        String lower = input.toLowerCase(Locale.ROOT);
        if (input.contains("...") || lower.contains("repeat") || lower.contains("lặp") || lower.contains("x ")) {
            return "input chứa dữ liệu rút gọn/mô tả lặp, không phải dữ liệu thật";
        }
        String[] tokens = input.trim().split("\\s+");
        if (tokens.length < 2) return null;
        try {
            long n = Long.parseLong(tokens[0]);
            if (n < 0 || n > 1_000_000) return null;
            int numbersAfterN = 0;
            for (int i = 1; i < tokens.length; i++) {
                if (tokens[i].matches("[-+]?\\d+")) numbersAfterN++;
            }
            if (n >= 20 && numbersAfterN < n) {
                return "khai báo n=" + n + " nhưng chỉ có " + numbersAfterN + " số phía sau";
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return null;
    }



    private boolean isSortThreeIntegersProblem(String problem) {
        if (problem == null) return false;
        String p = normalizeForDetect(problem);
        boolean hasThree = p.contains("3 so") || p.contains("3 se") || p.contains("ba so") || p.contains("three integers") || p.contains("3 integers");
        boolean hasABC = p.contains("a, b, c") || p.contains("a,b,c") || p.contains("a b c") || p.contains("abc");
        boolean hasSort = p.contains("sap xep")
                || p.contains("thu tu tu be den lon")
                || p.contains("tu be den lon")
                || p.contains("tu nho den lon")
                || p.contains("be den lon")
                || p.contains("tang dan")
                || p.contains("ascending")
                || p.contains("sort")
                // OCR lỗi phổ biến: "thi ty tir bé dén Ién", "tht tu tir..."
                || (p.contains("tir be") && (p.contains("den len") || p.contains("den lon")))
                || (p.contains("ty tir") && p.contains("be"))
                || (p.contains("tht tu") && p.contains("be"));
        return hasThree && hasABC && hasSort;
    }

    private String normalizeForDetect(String s) {
        String p = s.toLowerCase(Locale.ROOT);
        p = java.text.Normalizer.normalize(p, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        p = p.replace('đ', 'd');
        p = p.replace("se", "so").replace("sé", "so").replace("s6", "so").replace("3s6", "3 so").replace("3sé", "3 so").replace("3se", "3 so");
        p = p.replace("nguyen", "nguyen").replace("tir", "tu").replace("thi ty", "thu tu").replace("tht tu", "thu tu");
        p = p.replace("ien", "lon").replace("ien", "lon").replace("len", "lon");
        p = p.replaceAll("[^a-z0-9,]+", " ").replaceAll("\\s+", " ").trim();
        return p;
    }

    private List<TestCase> makeSortThreeIntegerCases(int need) {
        int[][] base = new int[][]{
                {8, 3, 9},
                {1, 2, 3},
                {3, 2, 1},
                {2, 1, 3},
                {3, 1, 2},
                {1, 1, 1},
                {1, 1, 1000},
                {1000, 1, 1},
                {1000, 999, 998},
                {500, 1000, 1},
                {7, 7, 3},
                {4, 9, 4},
                {1000, 1000, 1},
                {42, 42, 999},
                {123, 456, 789},
                {789, 123, 456}
        };
        List<TestCase> result = new ArrayList<>();
        int idx = 0;
        while (result.size() < need) {
            int[] v;
            if (idx < base.length) {
                v = base[idx];
            } else {
                int a = 1 + Math.floorMod(idx * 37 + 11, 1000);
                int b = 1 + Math.floorMod(idx * 71 + 23, 1000);
                int c = 1 + Math.floorMod(idx * 97 + 31, 1000);
                v = new int[]{a, b, c};
            }
            int[] sorted = Arrays.copyOf(v, 3);
            Arrays.sort(sorted);
            String input = v[0] + " " + v[1] + " " + v[2];
            String output = sorted[0] + " " + sorted[1] + " " + sorted[2];
            result.add(new TestCase(input, output));
            idx++;
        }
        return result;
    }

    private String sortThreeIntegerCodePack() {
        return "[AC]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    ios::sync_with_stdio(false); cin.tie(nullptr);\n" +
            "    long long a,b,c; if(!(cin>>a>>b>>c)) return 0;\n" +
            "    vector<long long> v={a,b,c}; sort(v.begin(), v.end());\n" +
            "    cout << v[0] << ' ' << v[1] << ' ' << v[2];\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n[WA]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    long long a,b,c; if(!(cin>>a>>b>>c)) return 0;\n" +
            "    // Sai cố ý: chỉ đổi a,b một lần, không sắp xếp đủ 3 phần tử.\n" +
            "    if(a>b) swap(a,b);\n" +
            "    cout << a << ' ' << b << ' ' << c;\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n[TLE]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    long long a,b,c; cin>>a>>b>>c;\n" +
            "    while(true){}\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n";
    }

    private boolean isLinearEquationProblem(String problem) {
        if (problem == null) return false;
        String p = problem.toLowerCase(Locale.ROOT);
        return (p.contains("ax + b") || p.contains("ax+b") || p.contains("a*x+b"))
                && (p.contains("infinite solutions") || p.contains("no solution")
                    || p.contains("vô số") || p.contains("vô nghiệm") || p.contains("nghiệm nguyên"));
    }

    private List<TestCase> makeLinearEquationCases(int need) {
        int[][] base = new int[][]{
                {1, 0}, {1, -5}, {2, -4}, {2, -3}, {-2, 4}, {-2, 3},
                {0, 0}, {0, 5}, {0, -7}, {100, -100}, {-100, -100}, {7, 0},
                {5, 100}, {10, -100}, {-10, 100}, {99, -98}
        };
        List<TestCase> result = new ArrayList<>();
        int idx = 0;
        while (result.size() < need) {
            int[] v;
            if (idx < base.length) {
                v = base[idx];
            } else {
                int a = -100 + Math.floorMod(idx * 17, 201);
                int b = -100 + Math.floorMod(idx * 31, 201);
                v = new int[]{a, b};
            }
            result.add(new TestCase(v[0] + " " + v[1], linearEquationAnswer(v[0], v[1])));
            idx++;
        }
        return result;
    }

    private String linearEquationAnswer(int a, int b) {
        if (a == 0 && b == 0) return "INFINITE SOLUTIONS";
        if (a == 0) return "NO SOLUTION";
        if ((-b) % a != 0) return "NO SOLUTION";
        return String.valueOf((-b) / a);
    }

    private String linearEquationCodePack() {
        return "[AC]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    long long a,b; if(!(cin>>a>>b)) return 0;\n" +
            "    if(a==0 && b==0) cout << \"INFINITE SOLUTIONS\";\n" +
            "    else if(a==0) cout << \"NO SOLUTION\";\n" +
            "    else if((-b)%a!=0) cout << \"NO SOLUTION\";\n" +
            "    else cout << (-b)/a;\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n[WA]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){\n" +
            "    long long a,b; cin>>a>>b;\n" +
            "    // Sai cố ý: không xét vô nghiệm/vô số nghiệm và chia nguyên trực tiếp.\n" +
            "    if(a==0) cout << 0; else cout << (-b)/a;\n" +
            "    return 0;\n" +
            "}\n" +
            "```\n\n[TLE]\n```cpp\n" +
            "#include <bits/stdc++.h>\n" +
            "using namespace std;\n" +
            "int main(){ long long a,b; cin>>a>>b; while(true){} return 0; }\n" +
            "```\n";
    }


    private boolean isAscendingGardenProblem(String problem) {
        if (problem == null) return false;
        String p = problem.toLowerCase(Locale.ROOT);
        return p.contains("the ascending garden")
                || p.contains("perfectly ascending aesthetic")
                || (p.contains("watering") && p.contains("schedule") && p.contains("strictly increasing"))
                || (p.contains("divine growth") && p.contains("essence"));
    }

    private List<TestCase> makeAscendingGardenCases(int need) {
        List<TestCase> result = new ArrayList<>();
        int[][] meta = new int[][]{
                {1,1}, {2,1}, {2,1}, {3,1}, {3,2}, {4,1}, {4,2}, {5,2}, {5,3},
                {6,2}, {6,4}, {8,3}, {10,4}, {12,5}, {15,8}, {20,10}, {20,20}
        };
        long[][] arrays = new long[][]{
                {1},
                {1,1},
                {2,1},
                {1,2,3},
                {3,2,1},
                {1,1,1,1},
                {1,3,2,4},
                {1,2,3,4,5},
                {5,4,3,2,1},
                {2,2,2,2,2,2},
                {1,5,1,5,1,5},
                {1,2,1,2,1,2,1,2},
                {10,1,10,1,10,1,10,1,10,1},
                {1,20,1,20,1,20,1,20,1,20,1,20},
                {5,4,6,2,7,1,8,3,9,2,10,1,11,2,12},
                {20,19,18,17,16,15,14,13,12,11,10,9,8,7,6,5,4,3,2,1},
                {1,1,2,2,3,3,4,4,5,5,6,6,7,7,8,8,9,9,10,10}
        };
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; result.size() < need && i < arrays.length; i++) {
            int n = arrays[i].length;
            int k = meta[Math.min(i, meta.length - 1)][1];
            k = Math.max(1, Math.min(20, k));
            addAscendingGardenCase(result, seen, arrays[i], k);
        }
        int seed = 1;
        while (result.size() < need) {
            int n = 1 + Math.floorMod(seed * 7, 20);
            int k = 1 + Math.floorMod(seed * 5 + 3, 20);
            long[] a = new long[n];
            for (int i = 0; i < n; i++) {
                long v;
                switch (seed % 5) {
                    case 0: v = i + 1; break;
                    case 1: v = n - i; break;
                    case 2: v = 1 + (i % 4); break;
                    case 3: v = (i % 2 == 0) ? 1 : 20; break;
                    default:
                        long x = (seed * 37L + i * 17L + 11L) % 20L;
                        v = x + 1;
                }
                a[i] = Math.max(1, Math.min(20, v));
            }
            addAscendingGardenCase(result, seen, a, k);
            seed++;
        }
        return result;
    }

    private void addAscendingGardenCase(List<TestCase> result, Set<String> seen, long[] a, int k) {
        String input = formatNkArrayInput(a.length, k, a);
        if (seen.add(normalizeInputKey(input))) {
            result.add(new TestCase(input, String.valueOf(countAscendingGardenSchedules(a, k))));
        }
    }

    private long countAscendingGardenSchedules(long[] a, int k) {
        final long MOD = 1000000007L;
        int n = a.length;
        long[][] comb = new long[k + 1][k + 1];
        for (int i = 0; i <= k; i++) {
            comb[i][0] = comb[i][i] = 1;
            for (int j = 1; j < i; j++) comb[i][j] = (comb[i - 1][j - 1] + comb[i - 1][j]) % MOD;
        }
        int sentinel = k + 1;
        long[][][] dp = new long[k + 1][k + 1][k + 2];
        dp[k][0][sentinel] = 1;
        for (int pos = 0; pos < n; pos++) {
            long[][][] ndp = new long[k + 1][k + 1][k + 2];
            for (int unstarted = 0; unstarted <= k; unstarted++) {
                for (int active = 0; active <= k; active++) {
                    for (int prevIdx = 0; prevIdx <= k + 1; prevIdx++) {
                        long ways = dp[unstarted][active][prevIdx];
                        if (ways == 0) continue;
                        int prevH = (prevIdx == sentinel) ? -1 : prevIdx;
                        for (int start = 0; start <= unstarted; start++) {
                            int h = active + start;
                            if (pos > 0 && !(a[pos - 1] + prevH < a[pos] + h)) continue;
                            long wStart = comb[unstarted][start];
                            for (int end = 0; end <= h; end++) {
                                int nu = unstarted - start;
                                int na = h - end;
                                long add = (((ways * wStart) % MOD) * comb[h][end]) % MOD;
                                ndp[nu][na][h] = (ndp[nu][na][h] + add) % MOD;
                            }
                        }
                    }
                }
            }
            dp = ndp;
        }
        long ans = 0;
        for (int last = 0; last <= k; last++) ans = (ans + dp[0][0][last]) % MOD;
        return ans;
    }

    private String ascendingGardenReferenceCode() {
        return "#include <bits/stdc++.h>\n" +
            "using namespace std; const long long MOD=1000000007LL;\n" +
            "int main(){ ios::sync_with_stdio(false); cin.tie(nullptr);\n" +
            " int n,k; if(!(cin>>n>>k)) return 0; vector<long long>a(n); for(int i=0;i<n;i++) cin>>a[i];\n" +
            " vector<vector<long long>> C(k+1, vector<long long>(k+1));\n" +
            " for(int i=0;i<=k;i++){ C[i][0]=C[i][i]=1; for(int j=1;j<i;j++) C[i][j]=(C[i-1][j-1]+C[i-1][j])%MOD; }\n" +
            " int S=k+1; vector dp(k+1, vector(k+1, vector<long long>(k+2,0))), ndp=dp; dp[k][0][S]=1;\n" +
            " for(int pos=0; pos<n; pos++){ for(auto &x: ndp) for(auto &y: x) fill(y.begin(), y.end(), 0);\n" +
            "  for(int u=0;u<=k;u++) for(int act=0;act<=k;act++) for(int pi=0;pi<=k+1;pi++){ long long ways=dp[u][act][pi]; if(!ways) continue; int prev=(pi==S?-1:pi);\n" +
            "   for(int st=0; st<=u; st++){ int h=act+st; if(pos>0 && !(a[pos-1]+prev < a[pos]+h)) continue;\n" +
            "    for(int en=0; en<=h; en++){ int nu=u-st, na=h-en; long long add=ways*C[u][st]%MOD*C[h][en]%MOD; ndp[nu][na][h]=(ndp[nu][na][h]+add)%MOD; }\n" +
            "   }\n" +
            "  } dp.swap(ndp); }\n" +
            " long long ans=0; for(int last=0; last<=k; last++) ans=(ans+dp[0][0][last])%MOD; cout<<ans; return 0; }\n";
    }

    private String ascendingGardenCodePack() {
        String ac = ascendingGardenReferenceCode();
        return "[AC]\n```cpp\n" + ac + "```\n\n" +
            "[WA]\n```cpp\n" +
            "#include <bits/stdc++.h>\nusing namespace std;\nint main(){ ios::sync_with_stdio(false); cin.tie(nullptr); int n,k; if(!(cin>>n>>k)) return 0; vector<long long>a(n); for(int i=0;i<n;i++) cin>>a[i]; long long ans=1; for(int i=1;i<n;i++) if(a[i-1]>=a[i]) ans=0; cout<<ans; return 0; }\n" +
            "```\n\n[TLE]\n```cpp\n" + universalTleCode().trim() + "\n```\n";
    }

    private boolean isMaxSubarrayProblem(String problem) {
        if (problem == null) return false;
        String p = problem.toLowerCase(Locale.ROOT);
        return (p.contains("đoạn con") || p.contains("subarray") || p.contains("sub-array"))
                && (p.contains("tổng lớn nhất") || p.contains("maximum subarray") || p.contains("max subarray"));
    }

    private List<TestCase> makeMaxSubarrayCases(int need) {
        List<long[]> arrays = new ArrayList<>();

        // Các case nhỏ: bắt lỗi khởi tạo, all-negative, có số 0, tràn int.
        arrays.add(new long[]{0});
        arrays.add(new long[]{-1});
        arrays.add(new long[]{1});
        arrays.add(new long[]{-1000000000L});
        arrays.add(new long[]{1000000000L});
        arrays.add(new long[]{-1000000000L, 1000000000L});
        arrays.add(new long[]{-1, -2, -3, -4, -5});
        arrays.add(new long[]{1, 2, 3, 4, 5});
        arrays.add(new long[]{-1, 2, -3, 4, -5});

        // Các case vừa/lớn được đặt sớm để spinner mặc định 12 vẫn bắt được TLE O(n^3)
        // nhưng input vẫn liệt kê đầy đủ, không dùng dấu ... hoặc mô tả lặp.
        arrays.add(allSame(3000, 1));
        arrays.add(patternArray(3500, -1, 2, 800));
        arrays.add(blockArray(4000, -1000000000L, 1000000000L, 2000));

        // Các case bổ sung bắt WA tinh vi và overflow long/int.
        arrays.add(new long[]{5, -100, 6, 7, -1, 2});
        arrays.add(new long[]{1000000000L, 1000000000L, -1, 1000000000L});
        arrays.add(new long[]{-5, 4, -1, 2, 1, -5, 4});
        arrays.add(patternArray(4200, -2, 3, 900));
        arrays.add(blockArray(4500, 1000000000L, -1000000000L, 3000));
        arrays.add(allSame(3000, -1));

        List<TestCase> result = new ArrayList<>();
        int idx = 0;
        while (result.size() < need) {
            long[] a;
            if (idx < arrays.size()) {
                a = arrays.get(idx);
            } else {
                int len = 700 + (idx * 137 % 1600);
                a = mixedArray(len, idx);
            }
            result.add(arrayCase(a));
            idx++;
        }
        return result;
    }

    private String internalReferenceOutput(String problem, String input) {
        try {
            if (isAscendingGardenProblem(problem)) {
                Scanner sc = new Scanner(input == null ? "" : input);
                if (!sc.hasNextInt()) return null;
                int n = sc.nextInt();
                if (!sc.hasNextInt()) return null;
                int k = sc.nextInt();
                if (n <= 0 || k < 0 || k > 200) return null;
                long[] a = new long[n];
                for (int i = 0; i < n; i++) {
                    if (!sc.hasNextLong()) return null;
                    a[i] = sc.nextLong();
                }
                return String.valueOf(countAscendingGardenSchedules(a, k));
            }
            if (isMaxSubarrayProblem(problem)) {
                Scanner sc = new Scanner(input == null ? "" : input);
                if (!sc.hasNextInt()) return null;
                int n = sc.nextInt();
                if (n <= 0) return null;
                long[] a = new long[n];
                for (int i = 0; i < n; i++) {
                    if (!sc.hasNextLong()) return null;
                    a[i] = sc.nextLong();
                }
                return String.valueOf(kadane(a));
            }
            if (isSortThreeIntegersProblem(problem)) {
                Scanner sc = new Scanner(input == null ? "" : input);
                long[] v = new long[3];
                for (int i = 0; i < 3; i++) {
                    if (!sc.hasNextLong()) return null;
                    v[i] = sc.nextLong();
                }
                Arrays.sort(v);
                return v[0] + " " + v[1] + " " + v[2];
            }
            if (isLinearEquationProblem(problem)) {
                Scanner sc = new Scanner(input == null ? "" : input);
                if (!sc.hasNextLong()) return null;
                long a = sc.nextLong();
                if (!sc.hasNextLong()) return null;
                long b = sc.nextLong();
                if (a == 0 && b == 0) return "INFINITE SOLUTIONS";
                if (a == 0) return "NO SOLUTION";
                if ((-b) % a != 0) return "NO SOLUTION";
                return String.valueOf((-b) / a);
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private TestCase arrayCase(long[] a) {
        StringBuilder in = new StringBuilder();
        in.append(a.length).append("\n");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) in.append(' ');
            in.append(a[i]);
        }
        return new TestCase(in.toString(), String.valueOf(kadane(a)));
    }

    private long kadane(long[] a) {
        long best = a[0], cur = a[0];
        for (int i = 1; i < a.length; i++) {
            cur = Math.max(a[i], cur + a[i]);
            best = Math.max(best, cur);
        }
        return best;
    }

    private long[] allSame(int n, long val) {
        long[] a = new long[n];
        Arrays.fill(a, val);
        return a;
    }

    private long[] patternArray(int n, long neg, long pos, int positiveBlockStart) {
        long[] a = new long[n];
        for (int i = 0; i < n; i++) a[i] = neg;
        for (int i = positiveBlockStart; i < Math.min(n, positiveBlockStart + n / 3); i++) a[i] = pos;
        return a;
    }

    private long[] blockArray(int n, long first, long second, int cut) {
        long[] a = new long[n];
        for (int i = 0; i < n; i++) a[i] = i < cut ? first : second;
        return a;
    }

    private long[] mixedArray(int n, int seed) {
        long[] a = new long[n];
        long x = seed * 1103515245L + 12345;
        for (int i = 0; i < n; i++) {
            x = (x * 48271 + 17) % 2147483647L;
            long v = (x % 2001) - 1000;
            if (i % 97 == 0) v = 1000000000L;
            if (i % 131 == 0) v = -1000000000L;
            a[i] = v;
        }
        return a;
    }



    /**
     * Auto stress bổ sung testcase ngay trước khi judge.
     * Mục tiêu là không chỉ chấm vài testcase AI sinh ra, mà mở rộng thêm nhiều
     * biến thể hợp lệ theo shape input để bắt WA/TLE tốt hơn. Với bài có oracle
     * nội bộ, output được tính ngay; với bài lạ, testcase được đánh dấu marker
     * và chỉ dùng AC oracle khi chưa có brute/reference tốt hơn.
     */
    private int autoStressTarget(String problem, int current) {
        if (current <= 0) return 0;
        int target = hasInternalOracle(problem) ? AUTO_STRESS_MAX_CASES : AUTO_STRESS_MIN_CASES;
        if (isAscendingGardenProblem(problem)) target = AUTO_STRESS_MIN_CASES;
        return Math.max(current, target);
    }

    private int addAutoStressCases(String problem, List<TestCase> cases, int targetCount) {
        if (cases == null || cases.isEmpty() || targetCount <= cases.size()) return 0;
        int before = cases.size();
        Set<String> seen = new LinkedHashSet<>();
        for (TestCase tc : cases) seen.add(normalizeInputKey(tc.getInput()));

        List<TestCase> candidates = new ArrayList<>();
        int candidateNeed = Math.max(targetCount + 20, targetCount + cases.size());
        if (isAscendingGardenProblem(problem)) candidates.addAll(makeAscendingGardenCases(candidateNeed));
        else if (isMaxSubarrayProblem(problem)) candidates.addAll(makeMaxSubarrayCases(candidateNeed));
        else if (isSortThreeIntegersProblem(problem)) candidates.addAll(makeSortThreeIntegerCases(candidateNeed));
        else if (isLinearEquationProblem(problem)) candidates.addAll(makeLinearEquationCases(candidateNeed));
        else candidates.addAll(buildDiverseFallbackCases(problem, cases, targetCount * 4 + 30));

        for (TestCase tc : candidates) {
            if (cases.size() >= targetCount) break;
            addStressCaseIfValid(problem, cases, seen, tc.getInput(), tc.getOutput());
        }

        int seed = 1;
        while (cases.size() < targetCount && seed <= 20000) {
            TestCase src = cases.get(Math.floorMod(seed - 1, cases.size()));
            String mutated = mutateNumericInputSafe(src.getInput(), seed + 997);
            addStressCaseIfValid(problem, cases, seen, mutated, USE_AC_OUTPUT_MARKER);
            seed++;
        }
        return cases.size() - before;
    }

    private boolean addStressCaseIfValid(String problem, List<TestCase> out, Set<String> seen,
                                         String input, String suggestedOutput) {
        String err = validateLikelyInput(input);
        if (err != null) return false;
        String key = normalizeInputKey(input);
        if (key.isBlank() || !seen.add(key)) return false;
        String output = suggestedOutput == null || suggestedOutput.isBlank() ? USE_AC_OUTPUT_MARKER : suggestedOutput.trim();
        String internal = internalReferenceOutput(problem, input);
        if (internal != null) output = internal;
        out.add(new TestCase(input.trim(), output));
        return true;
    }

    /**
     * Khi AI sinh thiếu testcase, app vẫn phải đủ số lượng để tiếp tục đánh giá WA/TLE.
     * Bản V14 không lặp lại sample nữa: nó suy luận shape input rồi tự tạo thêm
     * nhiều dạng input khác nhau. OUTPUT sẽ lấy từ AC oracle khi judge.
     */
    private List<TestCase> fillMissingCasesWithAcOracle(List<TestCase> baseCases, int need, String problem) {
        List<TestCase> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (TestCase tc : baseCases) {
            String err = validateLikelyInput(tc.getInput());
            if (err == null) {
                String key = normalizeInputKey(tc.getInput());
                if (seen.add(key)) result.add(tc);
            }
        }

        if (need <= 0) return result;

        List<TestCase> candidates = buildDiverseFallbackCases(problem, result, need * 4 + 20);
        for (TestCase tc : candidates) {
            if (result.size() >= need) break;
            String err = validateLikelyInput(tc.getInput());
            String key = normalizeInputKey(tc.getInput());
            if (err == null && seen.add(key)) result.add(tc);
        }

        // Cuối cùng mới dùng mutate, nhưng vẫn bắt buộc không trùng.
        int seed = 1;
        while (result.size() < need && seed < 10000) {
            TestCase src = result.isEmpty() ? new TestCase("1", USE_AC_OUTPUT_MARKER)
                    : result.get(Math.floorMod(seed - 1, result.size()));
            String mutated = mutateNumericInputSafe(src.getInput(), seed);
            String err = validateLikelyInput(mutated);
            String key = normalizeInputKey(mutated);
            if (err == null && !mutated.trim().isEmpty() && seen.add(key)) {
                result.add(new TestCase(mutated, USE_AC_OUTPUT_MARKER));
            }
            seed++;
        }

        if (result.size() < need) {
            log("Cảnh báo: không tạo đủ testcase fallback khác nhau. Hiện có " + result.size() + "/" + need + ".");
        }
        return result;
    }

    private List<TestCase> buildDiverseFallbackCases(String problem, List<TestCase> baseCases, int maxCandidate) {
        List<TestCase> out = new ArrayList<>();
        String sample = baseCases.isEmpty() ? "" : baseCases.get(0).getInput();
        String[] tokens = sample == null ? new String[0] : sample.trim().split("\\s+");
        boolean allInt = tokens.length > 0;
        for (String t : tokens) if (!t.matches("[-+]?\\d+")) { allInt = false; break; }

        if (allInt && tokens.length >= 3) {
            try {
                int n = Integer.parseInt(tokens[0]);
                // Dạng n k + n số: ví dụ The Ascending Garden.
                if (n >= 1 && tokens.length == n + 2) {
                    out.addAll(makeGenericNkArrayFallbacks(problem, maxCandidate));
                    return out;
                }
                // Dạng n + n số.
                if (n >= 1 && tokens.length == n + 1) {
                    out.addAll(makeGenericArrayFallbacks(problem, maxCandidate));
                    return out;
                }
            } catch (Exception ignored) {}
        }

        // Dạng 3 số hoặc ít biến độc lập.
        if (allInt && tokens.length == 3) {
            long[][] vals = {{1,1,1},{1,2,3},{3,2,1},{2,1,3},{1000,1,999},{-1,0,1},{0,0,0},{7,7,3},{5,-2,9},{123,456,789}};
            for (long[] v : vals) out.add(new TestCase(v[0] + " " + v[1] + " " + v[2], USE_AC_OUTPUT_MARKER));
            return out;
        }
        if (allInt && tokens.length == 2) {
            long[][] vals = {{1,1},{1,2},{2,1},{0,0},{0,5},{5,0},{-1,1},{100,100},{999,1},{17,31}};
            for (long[] v : vals) out.add(new TestCase(v[0] + " " + v[1], USE_AC_OUTPUT_MARKER));
            return out;
        }

        // Nếu input không phải toàn số, không tự bịa shape "1", "2", ... vì dễ sai format.
        // Thay vào đó chỉ mutate nhẹ trên chính các testcase đang có.
        if (!baseCases.isEmpty() && sample != null && !sample.trim().isEmpty()) {
            Set<String> seen = new LinkedHashSet<>();
            int seed = 1;
            while (out.size() < maxCandidate && seed <= maxCandidate * 5) {
                TestCase src = baseCases.get(Math.floorMod(seed - 1, baseCases.size()));
                String mutated = mutateNumericInputSafe(src.getInput(), seed);
                String key = normalizeInputKey(mutated);
                if (!key.isBlank() && seen.add(key) && validateLikelyInput(mutated) == null) {
                    out.add(new TestCase(mutated, USE_AC_OUTPUT_MARKER));
                }
                seed++;
            }
            return out;
        }

        // Fallback cuối cùng khi không có sample: các input nhỏ khác nhau.
        for (int i = 1; i <= Math.min(maxCandidate, 20); i++) {
            out.add(new TestCase(String.valueOf(i), USE_AC_OUTPUT_MARKER));
        }
        return out;
    }

    private List<TestCase> makeGenericNkArrayFallbacks(String problem, int maxCandidate) {
        List<TestCase> out = new ArrayList<>();
        int maxN = detectBound(problem, "n", 20);
        int maxK = detectBound(problem, "k", Math.min(20, Math.max(1, maxN)));
        maxN = Math.max(1, Math.min(maxN, 1200));
        maxK = Math.max(1, Math.min(maxK, 1200));

        int[] nList = uniquePositiveInts(1, 2, 3, 5, Math.min(10, maxN), Math.min(20, maxN), maxN);
        int[] kList = uniquePositiveInts(1, 2, 3, Math.min(5, maxK), maxK);
        for (int n : nList) {
            for (int k : kList) {
                if (out.size() >= maxCandidate) return out;
                if (k <= 0) continue;
                out.add(new TestCase(formatNkArrayInput(n, k, arrayPattern(n, 0)), USE_AC_OUTPUT_MARKER));
                if (out.size() >= maxCandidate) return out;
                out.add(new TestCase(formatNkArrayInput(n, k, arrayPattern(n, 1)), USE_AC_OUTPUT_MARKER));
                if (out.size() >= maxCandidate) return out;
                out.add(new TestCase(formatNkArrayInput(n, k, arrayPattern(n, 2)), USE_AC_OUTPUT_MARKER));
                if (out.size() >= maxCandidate) return out;
                out.add(new TestCase(formatNkArrayInput(n, k, arrayPattern(n, 3)), USE_AC_OUTPUT_MARKER));
                if (out.size() >= maxCandidate) return out;
                out.add(new TestCase(formatNkArrayInput(n, k, arrayPattern(n, 4)), USE_AC_OUTPUT_MARKER));
            }
        }
        return out;
    }

    private List<TestCase> makeGenericArrayFallbacks(String problem, int maxCandidate) {
        List<TestCase> out = new ArrayList<>();
        int maxN = detectBound(problem, "n", 1200);
        maxN = Math.max(1, Math.min(maxN, 1200));
        int[] nList = uniquePositiveInts(1, 2, 3, 5, Math.min(10, maxN), Math.min(50, maxN), maxN);
        for (int n : nList) {
            for (int pattern = 0; pattern <= 5 && out.size() < maxCandidate; pattern++) {
                out.add(new TestCase(formatArrayInput(arrayPattern(n, pattern)), USE_AC_OUTPUT_MARKER));
            }
        }
        return out;
    }

    private int detectBound(String problem, String name, int def) {
        if (problem == null) return def;
        String p = problem.toLowerCase(Locale.ROOT);
        // Bắt các dạng: n < 20, n <= 20, 1 <= n <= 20, k < 20.
        Pattern direct = Pattern.compile("(?i)" + Pattern.quote(name) + "\\s*(?:<=|<|≤)\\s*(\\d+)");
        Matcher m = direct.matcher(p);
        int best = -1;
        while (m.find()) {
            try { best = Math.max(best, Integer.parseInt(m.group(1))); } catch (Exception ignored) {}
        }
        Pattern range = Pattern.compile("(?i)(\\d+)\\s*(?:<=|<|≤)\\s*" + Pattern.quote(name) + "\\s*(?:<=|<|≤)\\s*(\\d+)");
        m = range.matcher(p);
        while (m.find()) {
            try { best = Math.max(best, Integer.parseInt(m.group(2))); } catch (Exception ignored) {}
        }
        return best > 0 ? best : def;
    }

    private int[] uniquePositiveInts(int... vals) {
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        for (int v : vals) if (v > 0) set.add(v);
        int[] arr = new int[set.size()];
        int i = 0;
        for (Integer v : set) arr[i++] = v;
        return arr;
    }

    private long[] arrayPattern(int n, int pattern) {
        long[] a = new long[Math.max(1, n)];
        switch (pattern % 6) {
            case 0: // tăng dần
                for (int i = 0; i < a.length; i++) a[i] = i + 1;
                break;
            case 1: // giảm dần
                for (int i = 0; i < a.length; i++) a[i] = a.length - i;
                break;
            case 2: // bằng nhau
                Arrays.fill(a, 1);
                break;
            case 3: // zigzag
                for (int i = 0; i < a.length; i++) a[i] = (i % 2 == 0) ? 1 : Math.min(20, i + 2);
                break;
            case 4: // lặp khối
                for (int i = 0; i < a.length; i++) a[i] = 1 + (i % 5);
                break;
            default: // pseudo-random nhỏ
                long x = 17;
                for (int i = 0; i < a.length; i++) {
                    x = (x * 37 + 11) % 20;
                    a[i] = x + 1;
                }
                break;
        }
        return a;
    }

    private String formatNkArrayInput(int n, int k, long[] a) {
        StringBuilder sb = new StringBuilder();
        sb.append(n).append(' ').append(k).append('\n');
        for (int i = 0; i < n; i++) {
            if (i > 0) sb.append(' ');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    private String formatArrayInput(long[] a) {
        StringBuilder sb = new StringBuilder();
        sb.append(a.length).append('\n');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    private String mutateNumericInputSafe(String input, int seed) {
        if (input == null || input.trim().isEmpty()) return input;
        String trimmed = input.trim();
        String[] tokens = trimmed.split("\\s+");
        boolean allInt = true;
        for (String t : tokens) if (!t.matches("[-+]?\\d+")) { allInt = false; break; }
        if (!allInt) return trimmed;

        try {
            long nLong = Long.parseLong(tokens[0]);
            if (nLong >= 1 && nLong <= 200000 && tokens.length == nLong + 2) {
                int n = (int)nLong;
                long k = Long.parseLong(tokens[1]);
                long[] a = new long[n];
                for (int i = 0; i < n; i++) a[i] = Long.parseLong(tokens[i + 2]);
                if (seed % 4 == 0) Collections.reverse(asLongList(a));
                else if (seed % 4 == 1) for (int i = 0; i < n; i++) a[i] = 1 + ((i + seed) % 20);
                else if (seed % 4 == 2) Arrays.fill(a, 1 + (seed % 20));
                else for (int i = 0; i < n; i++) a[i] = (i % 2 == 0) ? 1 : Math.min(20, seed + i);
                return formatNkArrayInput(n, Math.max(1, (int)Math.abs(k)), a);
            }
            if (nLong >= 1 && nLong <= 200000 && tokens.length == nLong + 1) {
                int n = (int)nLong;
                long[] a = new long[n];
                for (int i = 0; i < n; i++) a[i] = Long.parseLong(tokens[i + 1]);
                if (seed % 3 == 0) reverseArray(a);
                else if (seed % 3 == 1) for (int i = 0; i < n; i += 2) a[i] = -a[i];
                else for (int i = 0; i < n; i++) a[i] += seed;
                return formatArrayInput(a);
            }
        } catch (Exception ignored) {}

        // Với biến độc lập: thay đổi từng số nhỏ để có input mới.
        String[] out = tokens.clone();
        for (int i = 0; i < out.length; i++) {
            try {
                long v = Long.parseLong(out[i]);
                out[i] = String.valueOf(v + ((seed + i) % 5) - 2);
            } catch (Exception ignored) {}
        }
        return String.join(" ", out);
    }

    private List<Long> asLongList(long[] a) {
        return new AbstractList<Long>() {
            public Long get(int index) { return a[index]; }
            public int size() { return a.length; }
            public Long set(int index, Long element) { long old = a[index]; a[index] = element; return old; }
        };
    }

    private void reverseArray(long[] a) {
        for (int l = 0, r = a.length - 1; l < r; l++, r--) {
            long t = a[l]; a[l] = a[r]; a[r] = t;
        }
    }

    private List<TestCase> parseCases(String text) {
        List<TestCase> list = new ArrayList<>();
        // Primary format: ===CASE=== ... INPUT: ... OUTPUT: ... ===END===
        Pattern p1 = Pattern.compile(
            "(?is)===CASE===\\s*INPUT:\\s*(.*?)\\s*OUTPUT:\\s*(.*?)\\s*===END===");
        Matcher m1 = p1.matcher(text);
        while (m1.find()) list.add(new TestCase(m1.group(1).trim(), m1.group(2).trim()));

        if (!list.isEmpty()) return list;

        // Fallback: Case N... INPUT: ... OUTPUT: ... ---
        Pattern p2 = Pattern.compile(
            "(?is)Case\\s*\\d+.*?INPUT:\\s*(.*?)\\s*OUTPUT:\\s*(.*?)(?=\\n-{3,}|\\z)");
        Matcher m2 = p2.matcher(text);
        while (m2.find()) list.add(new TestCase(m2.group(1).trim(), m2.group(2).trim()));

        return list;
    }

    private String normalizeCasesAgainstStatement(List<TestCase> cases, String problem) {
        // No-op placeholder — normalization happens in Judge
        return "";
    }

    private String formatCaseOutput(String problem, List<TestCase> cases) {
        StringBuilder sb = new StringBuilder();
        sb.append("Sinh ").append(cases.size()).append(" testcase mạnh.\n");
        sb.append("-----------------------------\n");
        for (int i = 0; i < cases.size(); i++) {
            TestCase tc = cases.get(i);
            sb.append("Case ").append(i+1).append(":\n");
            sb.append("INPUT:\n").append(tc.getInput()).append("\n");
            sb.append("OUTPUT:\n").append(tc.getOutput()).append("\n");
            sb.append("-----------------------------\n");
        }
        return sb.toString();
    }


    private String formatCaseOutputWithJudge(String problem, List<TestCase> cases, String judgeResult) {
        Map<Integer, String> types = new HashMap<>();
        Pattern linePattern = Pattern.compile("\\[AC\\] Case (\\d+):\\s*(\\w+|-)\\s*\\((\\d+)ms\\)\\s*\\[WA\\]\\s*(\\w+|-)\\s*\\[TLE\\]\\s*(\\w+|-)(?:\\s*\\[TYPE\\]\\s*(\\w+))?");
        Matcher m = linePattern.matcher(judgeResult == null ? "" : judgeResult);
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            String ac = m.group(2);
            String wa = m.group(4);
            String tle = m.group(5);
            String type = m.group(6);
            if (type == null || type.isBlank()) type = deriveCaseConclusion(ac, wa, tle);
            types.put(idx, type);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("Sinh ").append(cases.size()).append(" testcase mạnh.");
        if (!types.isEmpty()) sb.append(" Đã phân loại AC/WA/TLE.");
        sb.append("\n");
        sb.append("-----------------------------\n");
        for (int i = 0; i < cases.size(); i++) {
            int idx = i + 1;
            TestCase tc = cases.get(i);
            String type = types.getOrDefault(idx, "CHƯA JUDGE");
            sb.append("Case ").append(idx).append(" [").append(type).append("]");
            sb.append(":\n");
            sb.append("INPUT:\n").append(tc.getInput()).append("\n");
            sb.append("OUTPUT:\n").append(tc.getOutput()).append("\n");
            sb.append("-----------------------------\n");
        }
        return sb.toString();
    }

    private String extractCodeBlock(String text, String label) {
        // FIX: Use possessive/atomic-style: match ``` fence that does NOT itself
        // contain another ```.  The key insight is we stop at the FIRST closing ```
        // that is on its own line, so we use [^`] to avoid crossing fence boundaries.

        // Strategy 1: [LABEL]\n```cpp\n<code>\n```
        // We split the text at label markers first so we only look inside the right block.
        Pattern labelSplit = Pattern.compile(
            "(?i)\\[AC\\]|\\[WA\\]|\\[TLE\\]");
        String[] segments = labelSplit.split(text);
        Matcher labelMatcher = labelSplit.matcher(text);
        List<String> labels  = new ArrayList<>();
        while (labelMatcher.find()) labels.add(labelMatcher.group().toUpperCase()
            .replace("[","").replace("]",""));

        for (int i = 0; i < labels.size(); i++) {
            if (!labels.get(i).equals(label.toUpperCase())) continue;
            // segment i+1 corresponds to this label's content
            if (i + 1 >= segments.length) continue;
            String seg = segments[i + 1];

            // Try to extract from ```cpp ... ``` fence within this segment
            Pattern fence = Pattern.compile(
                "(?s)```(?:cpp|c\\+\\+)?[ \\t]*\\r?\\n(.*?)\\r?\\n[ \\t]*```");
            Matcher fm = fence.matcher(seg);
            if (fm.find()) return fm.group(1).trim();

            // No fence: return the whole segment stripped of leading/trailing blank lines
            return seg.trim();
        }

        return "";
    }

    private String replaceCodeBlock(String text, String label, String newCode) {
        Pattern p = Pattern.compile(
            "(?is)(\\[" + label + "\\]\\s*```(?:cpp|c\\+\\+)?\\s*)(.*?)(\\s*```)");
        return p.matcher(text).replaceFirst("$1" + Matcher.quoteReplacement(newCode) + "$3");
    }

    private void updateStatusFromAnalysis(String json) {
        String title  = extractJsonField(json, "title",  "Chưa phân tích");
        String type   = extractJsonField(json, "type",   "UNKNOWN");
        String topic  = extractJsonField(json, "topic",  "No topic");
        setOverview("Đã phân tích", title, type, topic,
                    (Integer) testcaseSpinner.getValue(), "CA/WA/TLE");
    }

    private String extractJsonField(String json, String key, String def) {
        Pattern p = Pattern.compile("\"" + key + "\"\\s*:\\s*\"([^\"]+)\"");
        Matcher m = p.matcher(json);
        return m.find() ? m.group(1) : def;
    }

    private void setOverview(String status, String problem, String type,
                              String topic, int testcases, String mode) {
        SwingUtilities.invokeLater(() -> {
            chipStatus.setText(status);
            chipProblem.setText(problem);
            chipType.setText(type);
            chipTopic.setText(topic);
            chipTestcase.setText(testcases + " testcase");
            chipMode.setText(mode);
        });
    }

    private void setStatus(String msg) {
        SwingUtilities.invokeLater(() -> statusBar.setText(" " + msg));
    }

    private void log(String msg) {
        String safe = compactLogMessage(msg);
        String line = "[" + LocalDateTime.now().format(LOG_TIME_FORMAT) + "] " + safe;
        SwingUtilities.invokeLater(() -> {
            try {
                logArea.append(line + "\n");
                int extra = logArea.getDocument().getLength() - LOG_MAX_CHARS;
                if (extra > 0) {
                    logArea.getDocument().remove(0, Math.min(extra + 2000, logArea.getDocument().getLength()));
                    logArea.insert("[log đã tự rút gọn để UI không bị chậm]\n", 0);
                }
                logArea.setCaretPosition(logArea.getDocument().getLength());
            } catch (Exception ignored) {
                // Không để lỗi log làm ảnh hưởng luồng chính.
            }
        });
    }

    private String compactLogMessage(String msg) {
        if (msg == null) return "";
        String s = hideSecrets(msg);
        s = s.replace("\r", " ").replace("\n", " ").replaceAll("\\s+", " ").trim();
        int max = 240;
        if (s.length() > max) {
            s = s.substring(0, max) + " ... (rút gọn " + (msg.length() - max) + " ký tự)";
        }
        return s;
    }

    private static String formatDuration(long ms) {
        if (ms < 1000) return ms + "ms";
        long s = ms / 1000;
        long rem = ms % 1000;
        if (s < 60) return s + "." + String.format("%03d", rem) + "s";
        long m = s / 60;
        long ss = s % 60;
        return m + "m" + String.format("%02d", ss) + "s";
    }

    private static long avgMs(long sum, int count) {
        return count <= 0 ? 0 : Math.round(sum * 1.0 / count);
    }

    private void runTask(Callable<String> task, java.util.function.Consumer<String> onDone) {
        final long startNs = System.nanoTime();
        final String taskName = statusBar.getText() == null ? "Tác vụ" : statusBar.getText().trim();
        log("▶ " + (taskName.isBlank() ? "Bắt đầu tác vụ" : taskName));
        SwingWorker<String, Void> worker = new SwingWorker<>() {
            @Override protected String doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
                try {
                    onDone.accept(get());
                    log("✓ Xong sau " + formatDuration(elapsedMs));
                } catch (Exception e) {
                    String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                    log("✗ Lỗi sau " + formatDuration(elapsedMs) + ": " + msg);
                    setStatus("Lỗi: " + msg);
                }
            }
        };
        worker.execute();
    }



    private void loadPreviewImage(File file) {
        try {
            previewImage = ImageIO.read(file);
            refreshImagePreview();
        } catch (IOException ex) {
            previewImage = null;
            imagePreview.setIcon(null);
            imagePreview.setText("Không đọc được ảnh preview");
            log("Không đọc được preview ảnh: " + ex.getMessage());
        }
    }

    private void refreshImagePreview() {
        if (previewImage == null || imagePreview.getWidth() <= 20 || imagePreview.getHeight() <= 20) return;
        int maxW = Math.max(50, imagePreview.getWidth() - 24);
        int maxH = Math.max(50, imagePreview.getHeight() - 24);
        double scale = Math.min(maxW / (double) previewImage.getWidth(), maxH / (double) previewImage.getHeight());
        scale = Math.min(scale, 1.0); // không phóng to quá mức gây vỡ ảnh
        int w = Math.max(1, (int)Math.round(previewImage.getWidth() * scale));
        int h = Math.max(1, (int)Math.round(previewImage.getHeight() * scale));
        Image scaled = previewImage.getScaledInstance(w, h, Image.SCALE_SMOOTH);
        imagePreview.setIcon(new ImageIcon(scaled));
        imagePreview.setText(null);
        imagePreview.setToolTipText("Kích thước ảnh: " + previewImage.getWidth() + " x " + previewImage.getHeight()
                + " | Preview: " + w + " x " + h);
    }

    // ── Styling helpers ────────────────────────────────────────────────────

    private JTextArea createTextArea(boolean editable) {
        JTextArea ta = new JTextArea();
        ta.setEditable(editable);
        ta.setFont(new Font("Monospaced", Font.PLAIN, 14));
        ta.setBackground(PANEL_2);
        ta.setForeground(FG);
        ta.setCaretColor(FG);
        ta.setBorder(new EmptyBorder(6, 8, 6, 8));
        return ta;
    }

    private void styleTextArea(JTextArea ta, boolean editable) {
        ta.setEditable(editable);
        ta.setFont(new Font("Monospaced", Font.PLAIN, 14));
        ta.setBackground(PANEL_2);
        ta.setForeground(FG);
        ta.setCaretColor(FG);
    }

    private JScrollPane scrollPane(JTextArea ta) {
        JScrollPane sp = new JScrollPane(ta);
        sp.setBorder(darkBorder());
        sp.getViewport().setBackground(PANEL_2);
        return sp;
    }

    private JPanel wrapSingleArea(String title, JTextArea area) {
        JPanel p = new JPanel(new BorderLayout(0, 4));
        p.setBackground(PANEL);
        p.add(sectionLabel(title), BorderLayout.NORTH);
        p.add(scrollPane(area), BorderLayout.CENTER);
        return p;
    }

    private JLabel sectionLabel(String text) {
        JLabel l = new JLabel(text);
        l.setFont(new Font("SansSerif", Font.BOLD, 13));
        l.setForeground(FG);
        l.setBorder(new EmptyBorder(4, 8, 2, 0));
        return l;
    }

    private JButton createButton(String text) {
        JButton b = new JButton(text);
        styleSecondaryButton(b);
        return b;
    }

    private void stylePrimaryButton(JButton b, Color color) {
        b.setBackground(color);
        b.setForeground(new Color(0x1e, 0x1e, 0x2e));
        b.setFont(new Font("SansSerif", Font.BOLD, 13));
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(6, 16, 6, 16));
        styleButtonBase(b);
    }

    private void styleSecondaryButton(JButton b) {
        b.setBackground(PANEL_2);
        b.setForeground(FG);
        b.setFont(new Font("SansSerif", Font.PLAIN, 13));
        b.setFocusPainted(false);
        b.setBorder(new EmptyBorder(5, 12, 5, 12));
        styleButtonBase(b);
    }

    private void styleButtonBase(JButton b) {
        Color base = b.getBackground();
        Color hover = blend(base, Color.WHITE, 0.10);
        Color pressed = blend(base, Color.BLACK, 0.12);
        b.putClientProperty("baseBackground", base);
        b.setOpaque(true);
        b.setContentAreaFilled(true);
        b.setBorderPainted(false);
        b.setFocusPainted(false);
        b.setRolloverEnabled(false);
        b.addMouseListener(new MouseAdapter() {
            @Override public void mouseEntered(MouseEvent e) { if (b.isEnabled()) b.setBackground(hover); }
            @Override public void mouseExited(MouseEvent e) { b.setBackground(base); }
            @Override public void mousePressed(MouseEvent e) { if (b.isEnabled()) b.setBackground(pressed); }
            @Override public void mouseReleased(MouseEvent e) { if (b.isEnabled()) b.setBackground(hover); }
        });
    }

    private Color blend(Color a, Color b, double ratio) {
        ratio = Math.max(0.0, Math.min(1.0, ratio));
        int r = (int)Math.round(a.getRed()   * (1 - ratio) + b.getRed()   * ratio);
        int g = (int)Math.round(a.getGreen() * (1 - ratio) + b.getGreen() * ratio);
        int bl = (int)Math.round(a.getBlue() * (1 - ratio) + b.getBlue()  * ratio);
        return new Color(r, g, bl);
    }

    private void styleField(JTextField tf) {
        tf.setBackground(PANEL_2);
        tf.setForeground(FG);
        tf.setCaretColor(FG);
        tf.setBorder(BorderFactory.createCompoundBorder(
            darkBorder(), new EmptyBorder(3, 6, 3, 6)));
    }

    private void styleSpinner(JSpinner spinner) {
        spinner.setBackground(PANEL_2);
        spinner.setForeground(FG);
        spinner.setBorder(darkBorder());
        JComponent editor = spinner.getEditor();
        if (editor instanceof JSpinner.DefaultEditor de) {
            styleField(de.getTextField());
            de.getTextField().setHorizontalAlignment(JTextField.CENTER);
        }
    }

    private Border darkBorder() {
        return BorderFactory.createLineBorder(new Color(0x44, 0x44, 0x66), 1);
    }

    private void styleCombo(JComboBox<?> cb) {
        cb.setBackground(PANEL_2);
        cb.setForeground(FG);
        cb.setBorder(darkBorder());
        cb.setFont(new Font("SansSerif", Font.PLAIN, 12));
    }

    private void styleTabPane(JTabbedPane tp) {
        tp.setBackground(PANEL);
        tp.setForeground(FG);
        tp.setFont(new Font("SansSerif", Font.BOLD, 13));
    }

    private JLabel createLabel(String text) {
        JLabel l = new JLabel(text);
        l.setForeground(FG);
        l.setFont(new Font("SansSerif", Font.PLAIN, 13));
        return l;
    }

    private JLabel createSubLabel(String text) {
        JLabel l = new JLabel(text);
        l.setForeground(MUTED);
        l.setFont(new Font("SansSerif", Font.ITALIC, 11));
        return l;
    }

    // ── Sample problem ─────────────────────────────────────────────────────

    private String sampleProblem() {
        return "Cho một dãy số a1..n, hãy tìm tổng lớn nhất của một đoạn con liên tiếp.\n\n" +
               "Input:\n- Dòng đầu chứa n.\n- Dòng sau chứa n số nguyên.\n\n" +
               "Output:\n- In ra tổng lớn nhất.\n\n" +
               "Constraints:\n- 1 <= n <= 2e5\n- |ai| <= 1e9\n";
    }

    // ── Main ───────────────────────────────────────────────────────────────

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new MainUI().setVisible(true));
    }
}
