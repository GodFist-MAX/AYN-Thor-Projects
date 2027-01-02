package dev.thorfiles.cloud;

/** What the user got from a service for this app: its ID there, and a secret where the service has one. */
final class Client {
    final String id, secret;

    Client(String id, String secret) {
        this.id = id;
        this.secret = secret;
    }
}
