package dev.openassist.core.provider;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;
import okhttp3.Protocol;
import okhttp3.internal.platform.Platform;
import okhttp3.internal.tls.CertificateChainCleaner;
import okhttp3.internal.tls.TrustRootIndex;

/**
 * Allows cleartext HTTP only for hosts the user explicitly enabled with
 * "Allow insecure connections", while the Android manifest keeps cleartext
 * disabled globally.
 *
 * <p>OkHttp checks the process-wide {@code NetworkSecurityPolicy} through its
 * internal {@link Platform}. OkHttp 4.12 has no per-client cleartext opt-in, so
 * this wrapper delegates everything else to the platform OkHttp selected and
 * only widens the cleartext check for an explicit host allowlist.
 */
final class CleartextHosts {
    private static final Set<String> allowedHosts = ConcurrentHashMap.newKeySet();
    private static boolean installed;

    private CleartextHosts() {
    }

    static synchronized void allow(String host) {
        if (host == null || host.isBlank()) return;
        allowedHosts.add(host.toLowerCase(Locale.ROOT));
        if (installed) return;
        Platform original = Platform.get();
        Platform.Companion.resetForTests(new DelegatingPlatform(original));
        installed = true;
    }

    static boolean isAllowed(String host) {
        return host != null && allowedHosts.contains(host.toLowerCase(Locale.ROOT));
    }

    private static final class DelegatingPlatform extends Platform {
        private final Platform delegate;

        DelegatingPlatform(Platform delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean isCleartextTrafficPermitted(String hostname) {
            return CleartextHosts.isAllowed(hostname) || delegate.isCleartextTrafficPermitted(hostname);
        }

        @Override
        public SSLContext newSSLContext() {
            return delegate.newSSLContext();
        }

        @Override
        public X509TrustManager platformTrustManager() {
            return delegate.platformTrustManager();
        }

        @Override
        public X509TrustManager trustManager(SSLSocketFactory sslSocketFactory) {
            return delegate.trustManager(sslSocketFactory);
        }

        @Override
        public void configureTlsExtensions(SSLSocket sslSocket, String hostname, List<Protocol> protocols) {
            delegate.configureTlsExtensions(sslSocket, hostname, protocols);
        }

        @Override
        public void afterHandshake(SSLSocket sslSocket) {
            delegate.afterHandshake(sslSocket);
        }

        @Override
        public String getSelectedProtocol(SSLSocket sslSocket) {
            return delegate.getSelectedProtocol(sslSocket);
        }

        @Override
        public void connectSocket(Socket socket, InetSocketAddress address, int connectTimeout) throws IOException {
            delegate.connectSocket(socket, address, connectTimeout);
        }

        @Override
        public void log(String message, int level, Throwable thrown) {
            delegate.log(message, level, thrown);
        }

        @Override
        public Object getStackTraceForCloseable(String closer) {
            return delegate.getStackTraceForCloseable(closer);
        }

        @Override
        public void logCloseableLeak(String message, Object stackTrace) {
            delegate.logCloseableLeak(message, stackTrace);
        }

        @Override
        public CertificateChainCleaner buildCertificateChainCleaner(X509TrustManager trustManager) {
            return delegate.buildCertificateChainCleaner(trustManager);
        }

        @Override
        public TrustRootIndex buildTrustRootIndex(X509TrustManager trustManager) {
            return delegate.buildTrustRootIndex(trustManager);
        }

        @Override
        public SSLSocketFactory newSslSocketFactory(X509TrustManager trustManager) {
            return delegate.newSslSocketFactory(trustManager);
        }

        @Override
        public String toString() {
            return "OpenAssistCleartextPlatform(" + delegate + ")";
        }
    }
}
