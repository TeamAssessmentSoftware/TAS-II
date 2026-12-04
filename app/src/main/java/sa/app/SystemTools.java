package sa.app;

import java.nio.file.Path;

/** Full paths to the operating system programs the app starts, so a file of the same name elsewhere never runs. */
public final class SystemTools {

    private SystemTools() {
    }

    /** Windows PowerShell in the system folder. */
    public static String powershell() {
        String root = System.getenv("SystemRoot");
        return Path.of(root == null || root.isBlank() ? "C:\\Windows" : root, "System32", "WindowsPowerShell", "v1.0",
            "powershell.exe").toString();
    }
}
