package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException.Kind;

import java.util.Arrays;
import java.util.List;

/** Dropbox's sign-in, https://www.dropbox.com/developers/documentation/http/documentation#authorization, and its errors. */
final class DropboxService extends Service {
    private static final String TOKEN = "https://api.dropboxapi.com/oauth2/token";
    private static final String SCOPES = "account_info.read files.metadata.read files.content.read files.content.write";

    DropboxService() {
        super("dropbox", "Dropbox", new Value("dropbox.app_key", "App key", false, true));
    }

    @Override
    List<Step> steps() {
        return Arrays.asList(
                new Step("Make an app with “Scoped access” and “Full Dropbox”.").page("Developer Console", "https://www.dropbox.com/developers/console/apps"),
                new Step("On its “Settings” tab, add this address, with the slash at the end. “Allow public clients” stays on.").copy("Redirect URI", redirect(null, PORT)),
                new Step("On its “Permissions” tab, tick these four and save.").tick("Permissions", SCOPES.replace(' ', '\n')),
                new Step("Copy the App key from the “Settings” tab into the field here."));
    }

    @Override
    String permissions(String label) {
        return "https://www.dropbox.com/account/connected_apps";
    }

    @Override
    Way way(Client c) {
        return Way.PORT;
    }

    @Override
    String redirect(Client c, int port) {
        return "http://localhost:" + port + "/";
    }

    @Override
    boolean showsCode() {
        return true;
    }

    @Override
    String page(SignIn s) {
        return Request.url("https://www.dropbox.com/oauth2/authorize", "client_id", s.client.id, "redirect_uri", s.redirect,
                "response_type", "code", "scope", SCOPES, "code_challenge", s.challenge, "code_challenge_method", "S256",
                "token_access_type", "offline", "state", s.redirect == null ? null : s.state, "force_reauthentication", s.another ? "true" : null);
    }

    @Override
    Request swap(SignIn s, String code, String host) {
        return Request.post(TOKEN).form("client_id", s.client.id, "code", code, "code_verifier", s.verifier,
                "grant_type", "authorization_code", "redirect_uri", s.redirect);
    }

    @Override
    Request renew(Client c, String lasting, String audience) {
        return Request.post(TOKEN).form("client_id", c.id, "grant_type", "refresh_token", "refresh_token", lasting);
    }

    /** https://www.dropbox.com/developers/documentation/http/documentation#error-handling */
    @Override
    ApiException trouble(int status, Json a, String about) {
        if (status < 400) return null;
        String code = a.text("error_summary");
        if (code.isEmpty() && !a.at("error").text().isEmpty()) return signInTrouble(status, a);
        switch (status) {
            case 401:
                if (code.startsWith("missing_scope")) return new ApiException(Kind.SIGN_IN, "Dropbox needs all four permissions of the app. Sign in again.", code, a);
                return trouble(Kind.SIGN_IN, about, code, a).token();
            case 400: return trouble(Kind.UNSUPPORTED, about, code, a);
            case 403: return trouble(Kind.DENIED, about, code, a);
            case 409: break;
            case 429: return trouble(Kind.OFFLINE, about, code, a).busy();
            default: return status >= 500 ? trouble(Kind.OFFLINE, about, code, a).busy() : trouble(Kind.UNSUPPORTED, about, code, a);
        }
        if (code.contains("too_many_write_operations")) return trouble(Kind.OFFLINE, about, code, a).busy();
        if (code.contains("/conflict/")) return trouble(Kind.EXISTS, about, code, a);
        if (code.contains("not_found")) return trouble(Kind.NOT_FOUND, about, code, a);
        if (code.contains("insufficient_space") || code.contains("insufficient_quota")) return trouble(Kind.NO_SPACE, about, code, a);
        if (code.contains("malformed_path") || code.contains("disallowed_name")) return trouble(Kind.BAD_NAME, about, code, a);
        if (code.contains("no_write_permission") || code.contains("restricted_content") || code.contains("team_folder") || code.contains("/locked")
                || code.contains("operation_suppressed")) return trouble(Kind.DENIED, about, code, a);
        if (code.contains("too_large")) return trouble(Kind.TOO_BIG, about, code, a);
        if (code.contains("content_hash_mismatch")) return trouble(Kind.DAMAGED, about, code, a);
        if (code.contains("into_itself")) return new ApiException(Kind.UNSUPPORTED, "A folder can't go into itself.", code, a);
        if (code.contains("too_many_files")) return new ApiException(Kind.TOO_BIG, "“" + about + "” has too many files for Dropbox to do that in one go.", code, a);
        return trouble(Kind.UNSUPPORTED, about, code, a);
    }

    @Override
    Remote remote(Api api, String host) {
        return new Dropbox(api);
    }
}
