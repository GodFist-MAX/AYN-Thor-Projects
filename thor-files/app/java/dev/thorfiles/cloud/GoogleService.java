package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException.Kind;

import java.util.Arrays;
import java.util.List;

/** Google's sign-in, https://developers.google.com/identity/protocols/oauth2/native-app, and the errors of Google Drive. */
final class GoogleService extends Service {
    private static final String SCOPE = "https://www.googleapis.com/auth/drive", TOKEN = "https://oauth2.googleapis.com/token";
    private static final String CONSOLE = "https://console.cloud.google.com/";

    GoogleService() {
        super("google", "Google Drive",
                new Value("google.client_id", "Client ID", false, true).like(".+\\.apps\\.googleusercontent\\.com", "It ends in .apps.googleusercontent.com."),
                new Value("google.client_secret", "Client secret, only for a client of the type “Desktop app”", true, false));
    }

    @Override
    List<Step> steps() {
        return Arrays.asList(
                new Step("In Personal mode, make a client of the type “Android” with these two.").page("Personal mode", CONSOLE + "auth/overview/personal")
                        .copy("Package name", "dev.thorfiles").copy("SHA-1 fingerprint", Step.FINGERPRINT),
                new Step("Switch on the Google Drive API for the new project.").page("Google Drive API", CONSOLE + "apis/library/drive.googleapis.com"),
                new Step("Under “Data Access”, add this scope by hand.").page("Data Access", CONSOLE + "auth/scopes").copy("Scope", SCOPE),
                new Step("Open the client, then its advanced settings, and tick “Enable custom URI scheme”. Google can take some hours until that counts.")
                        .page("Clients", CONSOLE + "auth/clients"),
                new Step("Copy the Client ID into the field here."));
    }

    @Override
    String permissions(String label) {
        return "https://myaccount.google.com/linkedapps";
    }

    /** Google knows a client of the type "Android" by the app's signing key. It has no secret. */
    @Override
    Way way(Client c) {
        return c.secret.isEmpty() ? Way.APP : Way.ANY_PORT;
    }

    @Override
    String redirect(Client c, int port) {
        return c.secret.isEmpty() ? "dev.thorfiles:/oauth2redirect" : "http://127.0.0.1:" + port;
    }

    @Override
    String page(SignIn s) {
        return Request.url("https://accounts.google.com/o/oauth2/v2/auth", "client_id", s.client.id, "redirect_uri", s.redirect,
                "response_type", "code", "scope", SCOPE, "code_challenge", s.challenge, "code_challenge_method", "S256", "state", s.state,
                "login_hint", s.hint, "prompt", s.hint == null ? "select_account" : null);
    }

    @Override
    Request swap(SignIn s, String code, String host) {
        return Request.post(TOKEN).form("client_id", s.client.id, "client_secret", s.client.secret.isEmpty() ? null : s.client.secret,
                "code", code, "code_verifier", s.verifier, "grant_type", "authorization_code", "redirect_uri", s.redirect);
    }

    @Override
    boolean enough(Json tokens) {
        return (" " + tokens.text("scope") + " ").contains(" " + SCOPE + " ");
    }

    @Override
    Request renew(Client c, String lasting, String audience) {
        return Request.post(TOKEN).form("client_id", c.id, "client_secret", c.secret.isEmpty() ? null : c.secret,
                "refresh_token", lasting, "grant_type", "refresh_token");
    }

    /** https://developers.google.com/workspace/drive/api/guides/handle-errors */
    @Override
    ApiException trouble(int status, Json a, String about) {
        if (status < 400) return null;
        Json error = a.at("error");
        if (!error.text().isEmpty()) return signInTrouble(status, a);
        List<Json> all = error.at("errors").list();
        String code = all.isEmpty() ? error.text("status") : all.get(0).text("reason");
        switch (code) {
            case "userRateLimitExceeded": case "rateLimitExceeded": case "sharingRateLimitExceeded":
                return trouble(Kind.OFFLINE, about, code, a).busy();
            case "dailyLimitExceeded":
                return new ApiException(Kind.OFFLINE, "Your client ID has used up Google's limit for today.", code, a);
            case "accessNotConfigured": case "SERVICE_DISABLED":
                return new ApiException(Kind.DENIED, "The Google Drive API is switched off in the project of your client ID.", code, a);
            case "storageQuotaExceeded": case "quotaExceeded":
                return trouble(Kind.NO_SPACE, about, code, a);
            case "downloadQuotaExceeded":
                return new ApiException(Kind.DENIED, "“" + about + "” was loaded too often lately. Google allows it again tomorrow.", code, a);
            case "cannotDownloadAbusiveFile":
                return new ApiException(Kind.DENIED, "Google takes “" + about + "” for harmful and doesn't give it out.", code, a);
            case "exportSizeLimitExceeded":
                return new ApiException(Kind.TOO_BIG, "Google only turns documents of up to 10 MB into a file. “" + about + "” is bigger.", code, a);
            case "fileNotDownloadable": case "fileNotExportable":
                return trouble(Kind.UNSUPPORTED, about, code, a);
            case "numChildrenInNonRootLimitExceeded": case "myDriveHierarchyDepthLimitExceeded":
                return new ApiException(Kind.UNSUPPORTED, "Google Drive doesn't take that many items or folders inside each other.", code, a);
            default:
        }
        switch (status) {
            case 401: return trouble(Kind.SIGN_IN, about, code, a).token();
            case 403: return trouble(Kind.DENIED, about, code, a);
            case 404: case 410: return trouble(Kind.NOT_FOUND, about, code, a);
            case 409: return trouble(Kind.EXISTS, about, code, a);
            case 413: return trouble(Kind.TOO_BIG, about, code, a);
            case 408: case 429: return trouble(Kind.OFFLINE, about, code, a).busy();
            default: return status >= 500 ? trouble(Kind.OFFLINE, about, code, a).busy() : trouble(Kind.UNSUPPORTED, about, code, a);
        }
    }

    @Override
    Remote remote(Api api, String host) {
        return new Drive(api);
    }
}
