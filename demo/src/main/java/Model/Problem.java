package Model;

public class Problem {
    private final String title;
    private final String body;

    public Problem(String title, String body) {
        this.title = title;
        this.body  = body;
    }

    public String getTitle() { return title; }
    public String getBody()  { return body; }

    @Override
    public String toString()
    {
        return this.title;
    }
}
