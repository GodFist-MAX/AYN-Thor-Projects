package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException.Kind;

import java.util.Arrays;
import java.util.List;

/** pCloud's sign-in, https://docs.pcloud.com/methods/oauth_2.0/authorize.html, and its errors. Its tokens don't run out. */
final class PCloudService extends Service {
    PCloudService() {
        super("pcloud", "pCloud", new Value("pcloud.client_id", "Client ID", false, true), new Value("pcloud.client_secret", "Client secret", true, true));
    }

    @Override
    List<Step> steps() {
        return Arrays.asList(
                new Step("Ask pCloud for a new app for personal use, with access to all folders and write access. Its staff has to approve it.")
                        .page("My applications", "https://docs.pcloud.com/my_apps/"),
                new Step("When it is active, open it. On its “Settings” tab, add this address and set “Allow implicit grant” to “Disallow”.")
                        .copy("Redirect URI", redirect(null, PORT)),
                new Step("Copy the Client ID and the Client secret from the “Details” tab into the fields here."));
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
        return Request.url("https://my.pcloud.com/oauth2/authorize", "client_id", s.client.id, "response_type", "code",
                "redirect_uri", s.redirect, "state", s.redirect == null ? null : s.state, "force_reapprove", s.another ? "1" : null);
    }

    /** The United States and Europe. */
    @Override
    List<String> hosts() {
        return Arrays.asList("api.pcloud.com", "eapi.pcloud.com");
    }

    @Override
    Request swap(SignIn s, String code, String host) {
        return Request.post("https://" + host + "/oauth2_token").form("client_id", s.client.id, "client_secret", s.client.secret, "code", code);
    }

    @Override
    String lasts() {
        return "access_token";
    }

    @Override
    Request renew(Client c, String lasting, String audience) {
        return null;
    }

    /** https://docs.pcloud.com/errors/. They come with the status 200. */
    @Override
    ApiException trouble(int status, Json a, String about) {
        long result = a.number("result", 0);
        String code = Long.toString(result);
        if (result == 0) {
            if (status < 400) return null;
            switch (status) {
                case 401: return trouble(Kind.SIGN_IN, about, "", a).token();
                case 403: return trouble(Kind.DENIED, about, "", a);
                case 404: case 410: return trouble(Kind.NOT_FOUND, about, "", a);
                default: return status >= 500 || status == 408 || status == 429 ? trouble(Kind.OFFLINE, about, "", a).busy() : trouble(Kind.UNSUPPORTED, about, "", a);
            }
        }
        switch ((int) result) {
            case 1000: case 2000: case 2094: return trouble(Kind.SIGN_IN, about, code, a).token();
            case 2001: return trouble(Kind.BAD_NAME, about, code, a);
            case 2002: case 2005: case 2009: case 2010: return trouble(Kind.NOT_FOUND, about, code, a);
            case 2004: return trouble(Kind.EXISTS, about, code, a);
            case 2006: return new ApiException(Kind.EXISTS, "“" + about + "” isn't empty.", code, a);
            case 2008: return trouble(Kind.NO_SPACE, about, code, a);
            case 2003: case 2007: case 2023: case 2042: return trouble(Kind.DENIED, about, code, a);
            case 2028: return new ApiException(Kind.DENIED, "“" + about + "” is shared with others. End that on pCloud's website first.", code, a);
            case 2043: return new ApiException(Kind.UNSUPPORTED, "A folder can't go into itself.", code, a);
            case 2041: case 4000: return trouble(Kind.OFFLINE, about, code, a).busy();
            default: return result >= 5000 && result < 6000 ? trouble(Kind.OFFLINE, about, code, a).busy() : trouble(Kind.UNSUPPORTED, about, code, a);
        }
    }

    @Override
    Remote remote(Api api, String host) {
        return new PCloud(api, host);
    }
}
