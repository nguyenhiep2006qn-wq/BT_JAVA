package Service;

import Model.Problem;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ProblemSplitter {

    public List<Problem> split(String text) {
        List<Problem> result = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return result;
        }

        // Regex mạnh hơn, hỗ trợ nhiều dạng phổ biến trong đề thi VN/ICPC.
        // Đặc biệt hỗ trợ đề ICPC dạng "Problem A: Title", "Problem B: ...".
        String regex = "(?m)^\\s*(Bài|Câu)\\s*\\d+[A-Za-z]?\\b.*$|"
                     + "(?m)^\\s*(Problem|Question|Prob)\\s*[A-Za-z0-9]+\\s*[:\\-.].*$|"
                     + "(?m)^\\s*(Bài|Câu)\\s*\\d+\\s*\\(";
        
        Pattern pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
        Matcher matcher = pattern.matcher(text);

        List<Integer> positions = new ArrayList<>();
        while (matcher.find()) {
            positions.add(matcher.start());
        }

        if (positions.isEmpty()) {
            // Không tìm thấy dấu tách → coi toàn bộ là 1 bài
            String title = text.split("\\n", 2)[0].trim();
            if (title.length() > 60) {
                title = title.substring(0, 57) + "...";
            }
            result.add(new Problem(title.isEmpty() ? "Bài tập" : title, text.trim()));
            return result;
        }

        // Tách từng bài
        for (int i = 0; i < positions.size(); i++) {
            int start = positions.get(i);
            int end = (i + 1 < positions.size()) ? positions.get(i + 1) : text.length();

            String content = text.substring(start, end).trim();
            if (content.isEmpty()) continue;

            // Lấy dòng đầu tiên làm tiêu đề
            String[] lines = content.split("\\n", 2);
            String title = lines[0].trim();

            // Rút gọn tiêu đề nếu quá dài
            if (title.length() > 65) {
                title = title.substring(0, 62) + "...";
            }

            result.add(new Problem(title, content));
        }

        return result;
    }
}