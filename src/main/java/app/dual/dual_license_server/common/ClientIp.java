package app.dual.dual_license_server.common;

import java.net.InetSocketAddress;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.stereotype.Component;

/**
 * The caller's IP for rate limits. Uses the first {@code X-Forwarded-For} entry only when
 * {@code app.trust-proxy=true} (the app runs behind our own proxy); otherwise a client could
 * fake it, so the socket address is used.
 */
@Component
public class ClientIp {

	private final boolean trustProxy;

	public ClientIp(@Value("${app.trust-proxy:false}") boolean trustProxy) {
		this.trustProxy = trustProxy;
	}

	public String of(ServerHttpRequest request) {
		if (this.trustProxy) {
			String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
			if (forwarded != null && !forwarded.isBlank()) {
				return forwarded.split(",")[0].trim();
			}
		}
		InetSocketAddress remote = request.getRemoteAddress();
		return (remote != null && remote.getAddress() != null) ? remote.getAddress().getHostAddress() : "unknown";
	}

}
