import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import com.microsoft.playwright.*;

class BrowserTlsProbe {
    public static void main(String[] args) {
        String home = args[0];
        String url = args[1];
        try (var playwright = Playwright.create(new Playwright.CreateOptions()
                     .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1", "DEBUG", "", "PWDEBUG", "0")));
             var browser = playwright.chromium().launch(new BrowserType.LaunchOptions()
                     .setHeadless(true)
                     .setExecutablePath(Path.of(playwright.chromium().executablePath()))
                     .setEnv(Map.of("HOME", home, "PATH", System.getenv("PATH"), "XDG_CONFIG_HOME", home + "/.config"))
                     .setArgs(List.of("--host-resolver-rules=MAP pai01.home 127.0.0.1", "--no-proxy-server")));
             var context = browser.newContext(new Browser.NewContextOptions().setIgnoreHTTPSErrors(false))) {
            var page = context.newPage();
            page.setDefaultTimeout(15000);
            var response = page.navigate(url);
            if (response.status() != 200 || !Boolean.TRUE.equals(page.evaluate("window.isSecureContext"))
                    || !Boolean.TRUE.equals(page.evaluate("typeof PublicKeyCredential !== 'undefined'"))) {
                throw new IllegalStateException("TLS/secure-context probe failed");
            }
            if (!page.locator("body").textContent().equals("private-https-probe")) {
                throw new IllegalStateException("Unexpected fixture response");
            }
            System.out.println("Chromium: trusted TLS, exact pai01.home SAN/SNI, secure context and WebAuthn API available.");
        }
    }
}
