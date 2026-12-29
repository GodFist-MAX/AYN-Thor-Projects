package dev.crosswave.launcher.cast;

/** A Cast receiver on the network: a Chromecast, a Google TV, or a TV with Chromecast built in. */
public final class CastDevice {
    public final String id, name, model, host;
    public final int port;

    public CastDevice(String id, String name, String model, String host, int port) {
        this.id = id;
        this.name = name;
        this.model = model;
        this.host = host;
        this.port = port;
    }
}
