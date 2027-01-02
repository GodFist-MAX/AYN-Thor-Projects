package dev.thorfiles.cloud;

import dev.thorfiles.fs.SourceException.Kind;

import java.util.Arrays;
import java.util.List;

/** One of the services: how an account signs in there, and what its errors mean. */
abstract class Service {
    /** The port of the app's page that a browser goes back to, where a service wants to know it beforehand. */
    static final int PORT = 28417;

    /** How the browser brings the answer of a sign-in back. */
    enum Way {
        /** It opens an address that belongs to this app. */
        APP,
        /** It opens a page on this device, on the port that is registered. */
        PORT,
        /** It opens a page on this device, on any port. */
        ANY_PORT
    }

    /** Something that the user gets from the service once for this app. */
    static final class Value {
        /** Its name in the file keys/cloud.properties. */
        final String key;
        /** What the service's own page calls it. */
        final String label;
        final boolean secret, needed;
        private String pattern = "\\S*", shape = "There is a space in it.";

        Value(String key, String label, boolean secret, boolean needed) {
            this.key = key;
            this.label = label;
            this.secret = secret;
            this.needed = needed;
        }

        /** The service gives out nothing that looks different. Shape says it in words. */
        Value like(String pattern, String shape) {
            this.pattern = pattern;
            this.shape = shape;
            return this;
        }

        /** What is odd about a text that should be this value, or null. It is only a hint for somebody who copied the wrong thing. */
        String odd(String text) {
            String t = text.trim();
            return t.isEmpty() || t.matches(pattern) ? null : shape;
        }
    }

    final String id, name;
    final List<Value> values;

    Service(String id, String name, Value... values) {
        this.id = id;
        this.name = name;
        this.values = Arrays.asList(values);
    }

    static List<Service> all() {
        return Arrays.asList(Drive.SERVICE, Dropbox.SERVICE, OneDrive.SERVICE, PCloud.SERVICE);
    }

    /** Null if there is none with this ID. */
    static Service of(String id) {
        for (Service s : all()) if (s.id.equals(id)) return s;
        return null;
    }

    /** What the user does at the service to get the values, in short. */
    abstract List<Step> steps();

    /** The service's page where the user can take back what an app may do, or null if it names none. Label: what it calls the account. */
    String permissions(String label) {
        return null;
    }

    abstract Way way(Client c);

    /** The address that the browser goes back to. It has to be registered with the service exactly like this. */
    abstract String redirect(Client c, int port);

    /** The page where the user signs in. */
    abstract String page(SignIn s);

    /** Whether the page shows a code to copy when it has no address to go back to. */
    boolean showsCode() {
        return false;
    }

    /** The servers that can have an account, where that isn't always the same one. */
    List<String> hosts() {
        return Arrays.asList("");
    }

    /** Trades the code from the browser for a token. Host: one of {@link #hosts}. */
    abstract Request swap(SignIn s, String code, String host);

    /** Whether the user has allowed all that the app needs. Google lets people leave out single permissions. */
    boolean enough(Json tokens) {
        return true;
    }

    /** The name of the token that lasts, in the answer to {@link #swap}. */
    String lasts() {
        return "refresh_token";
    }

    /** Asks for a new short-lived token. Null if the lasting one is all there is. */
    abstract Request renew(Client c, String lasting, String audience);

    /** What an answer means, or null if nothing is wrong. */
    abstract ApiException trouble(int status, Json answer, String about);

    abstract Remote remote(Api api, String host);

    final ApiException trouble(Kind kind, String about, String code, Json answer) {
        return new ApiException(kind, sentence(kind, about), code, answer);
    }

    /** The answer of a server for sign-ins, which is the same everywhere: https://www.rfc-editor.org/rfc/rfc6749#section-5.2 */
    final ApiException signInTrouble(int status, Json a) {
        String code = a.text("error");
        switch (code) {
            case "invalid_grant": case "interaction_required": case "login_required": case "consent_required":
                return trouble(Kind.SIGN_IN, "", code, a);
            case "temporarily_unavailable": case "server_error":
                return trouble(Kind.OFFLINE, "", code, a).busy();
            default:
                if (status == 429 || status >= 500) return trouble(Kind.OFFLINE, "", code, a).busy();
                return new ApiException(Kind.DENIED, name + " refused the sign-in: " + words(a), code, a);
        }
    }

    /** What the service itself says about a failed sign-in, without the numbers that only its own staff can use. */
    static String words(Json a) {
        String s = a.text("error_description");
        if (s.isEmpty()) s = a.text("error");
        s = s.replaceAll("\\s+", " ").trim();
        int i = s.indexOf(" Trace ID:");
        if (i > 0) s = s.substring(0, i);
        return s.length() > 300 ? s.substring(0, 300) + "…" : s;
    }

    final String sentence(Kind kind, String about) {
        String it = about.isEmpty() ? "That" : "“" + about + "”";
        switch (kind) {
            case NOT_FOUND: return it + " isn't there any more.";
            case EXISTS: return it + " is there already.";
            case NO_SPACE: return name + " is full.";
            case TOO_BIG: return it + " is too big for " + name + ".";
            case BAD_NAME: return name + " doesn't take " + (about.isEmpty() ? "that name." : "the name " + it + ".");
            case OFFLINE: return name + " can't be reached right now.";
            case SIGN_IN: return "Sign in to " + name + " again.";
            case DAMAGED: return it + " arrived damaged.";
            case DENIED: return name + " doesn't allow that" + (about.isEmpty() ? "." : " for " + it + ".");
            default: return name + " can't do that" + (about.isEmpty() ? "." : " with " + it + ".");
        }
    }
}
