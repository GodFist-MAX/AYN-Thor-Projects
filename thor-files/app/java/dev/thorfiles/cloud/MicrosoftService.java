package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException.Kind;

import java.util.Arrays;
import java.util.List;

/** Microsoft's sign-in, https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow, and the errors of OneDrive. */
final class MicrosoftService extends Service {
    private static final String LOGIN = "https://login.microsoftonline.com/common/oauth2/v2.0/", SCOPES = "Files.ReadWrite offline_access";

    MicrosoftService() {
        super("onedrive", "OneDrive", new Value("onedrive.client_id", "Application (client) ID", false, true)
                .like("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", "It looks like 00000000-0000-0000-0000-000000000000."));
    }

    @Override
    List<Step> steps() {
        return Arrays.asList(
                new Step("Under “Entra ID › App registrations”, make a new registration for “Any Entra ID Tenant + Personal Microsoft accounts”.")
                        .page("Microsoft Entra admin center", "https://entra.microsoft.com"),
                new Step("Under “Manage › Authentication”, add this address for “Mobile and desktop applications”.").copy("Redirect URI", "http://localhost"),
                new Step("Under “API permissions”, add these two of “Microsoft Graph › Delegated permissions”.").tick("Permissions", SCOPES.replace(' ', '\n')),
                new Step("Copy the Application (client) ID from the overview into the field here."));
    }

    @Override
    String permissions(String label) {
        return label.endsWith(OneDrive.WORK) ? "https://myapps.microsoft.com" : "https://account.live.com/consent/Manage";
    }

    @Override
    Way way(Client c) {
        return Way.ANY_PORT;
    }

    /** Registered as http://localhost. Microsoft doesn't compare the port. */
    @Override
    String redirect(Client c, int port) {
        return "http://localhost:" + port;
    }

    /** The app only knows an account by the name of its owner, and the page would take that for an address. */
    @Override
    String page(SignIn s) {
        return Request.url(LOGIN + "authorize", "client_id", s.client.id, "redirect_uri", s.redirect, "response_type", "code",
                "response_mode", "query", "scope", SCOPES, "code_challenge", s.challenge, "code_challenge_method", "S256", "state", s.state,
                "prompt", "select_account");
    }

    @Override
    Request swap(SignIn s, String code, String host) {
        return Request.post(LOGIN + "token").form("client_id", s.client.id, "scope", SCOPES, "code", code, "code_verifier", s.verifier,
                "grant_type", "authorization_code", "redirect_uri", s.redirect);
    }

    /** From April 2027 on, the servers that have the files of companies and schools want a token of their own. */
    @Override
    Request renew(Client c, String lasting, String audience) {
        return Request.post(LOGIN + "token").form("client_id", c.id, "scope", audience == null ? SCOPES : audience + "/.default offline_access",
                "refresh_token", lasting, "grant_type", "refresh_token");
    }

    /** https://learn.microsoft.com/en-us/graph/errors */
    @Override
    ApiException trouble(int status, Json a, String about) {
        if (status < 400) return null;
        if (!a.at("error").text().isEmpty()) return signInTrouble(status, a);
        String code = a.at("error").text("code");
        switch (code) {
            case "itemNotFound": return trouble(Kind.NOT_FOUND, about, code, a);
            case "nameAlreadyExists": return trouble(Kind.EXISTS, about, code, a);
            case "quotaLimitReached": case "insufficientStorage": return trouble(Kind.NO_SPACE, about, code, a);
            case "maxFileSizeExceeded": return trouble(Kind.TOO_BIG, about, code, a);
            case "notSupported": return trouble(Kind.UNSUPPORTED, about, code, a);
            case "malwareDetected":
                return new ApiException(Kind.DENIED, "Microsoft takes “" + about + "” for harmful and doesn't give it out.", code, a);
            case "activityLimitReached": case "serviceNotAvailable": return trouble(Kind.OFFLINE, about, code, a).busy();
            default:
        }
        switch (status) {
            case 401: return trouble(Kind.SIGN_IN, about, code, a).token();
            case 403: return trouble(Kind.DENIED, about, code, a);
            case 404: case 410: return trouble(Kind.NOT_FOUND, about, code, a);
            case 409: return trouble(Kind.EXISTS, about, code, a);
            case 413: return trouble(Kind.TOO_BIG, about, code, a);
            case 423: return new ApiException(Kind.DENIED, "“" + about + "” is in use somewhere else.", code, a);
            case 507: return trouble(Kind.NO_SPACE, about, code, a);
            case 501: return trouble(Kind.UNSUPPORTED, about, code, a);
            case 408: case 429: case 509: return trouble(Kind.OFFLINE, about, code, a).busy();
            default: return status >= 500 ? trouble(Kind.OFFLINE, about, code, a).busy() : trouble(Kind.UNSUPPORTED, about, code, a);
        }
    }

    @Override
    Remote remote(Api api, String host) {
        return new OneDrive(api);
    }
}
