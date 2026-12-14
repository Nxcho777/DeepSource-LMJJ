package cl.duoc.deepsource.security;

public interface IdentityVerifier {
    Actor verify(String token) throws InvalidIdentity;

    class InvalidIdentity extends Exception {
        private final boolean authenticated;

        public InvalidIdentity(boolean authenticated) { this.authenticated = authenticated; }

        public boolean authenticated() { return authenticated; }
    }
}
