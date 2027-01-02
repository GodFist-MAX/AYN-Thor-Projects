package dev.thorfiles.view;

import dev.thorfiles.Check;
import dev.thorfiles.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PhotoFactsTest {
    private static String say(List<PhotoFacts.Fact> all) {
        StringBuilder s = new StringBuilder();
        for (PhotoFacts.Fact f : all) s.append(f.name).append('=').append(f.value).append('\n');
        return s.toString();
    }

    @Test
    public void everythingThere() {
        Map<String, String> m = new HashMap<>();
        m.put("Make", "Lumo");
        m.put("Model", "LUMO X3");
        m.put("LensModel", "Lumo 24 mm\u0000\u0007");
        m.put("ExposureTime", "0.008");
        m.put("FNumber", "1.8");
        m.put("PhotographicSensitivity", "200");
        m.put("FocalLength", "4320/1000");
        m.put("FocalLengthIn35mmFilm", "24");
        m.put("Flash", "16");
        m.put("GPSAltitude", "1234/10");
        Check.same("Camera=LUMO X3\nLens=Lumo 24 mm\nExposure=1/125 s  ·  f/1.8  ·  ISO 200  ·  4.3 mm (like 24 mm)\nFlash=Off\nPlace=12.50000, -7.25000  ·  123 m high\n",
                say(PhotoFacts.of(m::get, new float[] {12.5f, -7.25f})));
    }

    @Test
    public void nonsense() {
        Map<String, String> m = new HashMap<>();
        m.put("ExposureTime", "1/0");
        m.put("FNumber", "NaN");
        m.put("ISOSpeedRatings", "many");
        m.put("FocalLength", "0/0");
        m.put("DateTimeOriginal", "0000:00:00 00:00:00");
        m.put("Artist", "  ");
        Check.same("", say(PhotoFacts.of(m::get, new float[] {0, 0})));
        Check.same("", say(PhotoFacts.of(m::get, new float[] {500, 0})));
        m.put("DateTimeOriginal", "some day");
        m.put("Artist", "x".repeat(5000));
        List<PhotoFacts.Fact> all = PhotoFacts.of(m::get, null);
        Check.same("some day", all.get(0).value);
        Check.same(301, all.get(1).value.length());
    }

    @Test
    public void slowAndWhole() {
        Map<String, String> m = new HashMap<>();
        m.put("ExposureTime", "2.5");
        m.put("FNumber", "8.0");
        Check.same("Exposure=2.5 s  ·  f/8\n", say(PhotoFacts.of(m::get, null)));
        m.put("ExposureTime", "4");
        Check.same("Exposure=4 s  ·  f/8\n", say(PhotoFacts.of(m::get, null)));
    }
}
