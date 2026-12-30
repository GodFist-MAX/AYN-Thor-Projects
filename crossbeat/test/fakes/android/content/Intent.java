package android.content;

public class Intent {
    private final String action;

    public Intent(String action) {
        this.action = action;
    }

    public Intent(Context ctx, Class<?> target) {
        this("");
    }

    public String getAction() {
        return action;
    }
}
