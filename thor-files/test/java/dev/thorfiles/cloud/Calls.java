package dev.thorfiles.cloud;

import dev.thorfiles.Check;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** The list of all calls and their fields, test/files/cloud/calls.txt, which was compared with the services' own descriptions. */
final class Calls {
    private static final class Known {
        String method;
        Pattern url;
        final Set<String> address = new HashSet<>(), body = new HashSet<>(), answer = new HashSet<>();
    }

    private final List<Known> all = new ArrayList<>();

    Calls() throws IOException {
        for (String line : Files.readAllLines(Check.sample("cloud/calls.txt").toPath(), StandardCharsets.UTF_8)) {
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            Known k = all.isEmpty() ? null : all.get(all.size() - 1);
            if (line.startsWith("  ")) {
                (line.charAt(2) == '?' ? k.address : line.charAt(2) == ':' ? k.body : k.answer).addAll(Arrays.asList(line.substring(4).split(" ")));
                continue;
            }
            k = new Known();
            k.method = line.substring(0, line.indexOf(' '));
            StringBuilder url = new StringBuilder();
            for (String part : line.substring(k.method.length() + 1).split("(?=\\{)|(?<=\\})")) {
                url.append(part.equals("{}") ? "[^/?]+" : part.equals("{item}") ? "[^/?:]+(?::/[^/?:]+:?)?" : Pattern.quote(part));
            }
            k.url = Pattern.compile(url.toString());
            all.add(k);
        }
    }

    private Known find(Server.Call c) {
        for (Known k : all) if (k.method.equals(c.method) && k.url.matcher(c.url().replace("//eapi.", "//api.")).matches()) return k;
        return null;
    }

    /** What is wrong with the request, or null. */
    String wrong(Server.Call c, Set<String> bodyFields) {
        Known k = find(c);
        if (k == null) return "nobody knows the call " + c;
        Set<String> more = new TreeSet<>(c.fields().keySet());
        more.removeAll(k.address);
        if (!more.isEmpty()) return c + " has unknown fields in its address: " + more;
        more = new TreeSet<>(bodyFields);
        more.removeAll(k.body);
        return more.isEmpty() ? null : c + " has unknown fields in its body: " + more;
    }

    /** What is wrong with an answer, or null. */
    String wrong(Server.Call c, Json answer) {
        Known k = find(c);
        Set<String> more = names(answer);
        if (k != null) more.removeAll(k.answer);
        return more.isEmpty() ? null : "the answer to " + c + " has unknown fields: " + more;
    }

    /** All fields of a value, such as "item.name". Elements of a list count like the list itself, and what is in a folder in a folder like the first one. */
    static Set<String> names(Json j) {
        Set<String> all = new TreeSet<>();
        names(j, "", all);
        return all;
    }

    private static void names(Json j, String path, Set<String> all) {
        for (Json e : j.list()) names(e, path, all);
        for (String key : j.keys()) {
            String p = path.isEmpty() ? key : key.equals("contents") && path.endsWith(".contents") ? path : path + "." + key;
            Json v = j.at(key);
            boolean leaf = v.keys().isEmpty() && v.list().stream().allMatch(e -> e.keys().isEmpty());
            if (leaf && !(v.list().isEmpty() && v.toString().equals("[]"))) all.add(p);
            else names(v, p, all);
        }
    }
}
