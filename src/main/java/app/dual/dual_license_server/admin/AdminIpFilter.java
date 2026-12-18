package app.dual.dual_license_server.admin;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.common.security.ProblemResponses;
import app.dual.dual_license_server.common.web.ClientAddressArgumentResolver;

/**
 * When {@code app.admin.allowed-ips} is set, refuses every {@code /admin/v1/**} request from
 * another address with 403 {@code /problems/admin-ip-not-allowed}. Runs before Spring Security
 * (order -100), so sign-in is refused too.
 */
@Component
@Order(-200)
class AdminIpFilter implements WebFilter {

	private final List<Cidr> allowed;

	private final ClientAddressArgumentResolver clientAddress;

	AdminIpFilter(AdminProperties properties, ClientAddressArgumentResolver clientAddress) {
		this.allowed = properties.allowedIps().stream().map(Cidr::parse).toList();
		this.clientAddress = clientAddress;
	}

	@Override
	public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
		if (this.allowed.isEmpty() || !exchange.getRequest().getPath().value().startsWith("/admin/v1/")) {
			return chain.filter(exchange);
		}
		String ip = this.clientAddress.of(exchange.getRequest());
		byte[] address = literal(ip);
		boolean ok = address != null && this.allowed.stream().anyMatch(cidr -> cidr.contains(address));
		return ok ? chain.filter(exchange) : ProblemResponses.write(exchange.getResponse(), ErrorCode.ADMIN_IP_NOT_ALLOWED);
	}

	/**
	 * The bytes of an IPv4 or IPv6 literal, or null. Only literals reach {@link InetAddress}, so this
	 * never does a (blocking) DNS lookup.
	 */
	static byte[] literal(String ip) {
		if (ip == null || !(ip.matches("\\d{1,3}(\\.\\d{1,3}){3}") || (ip.contains(":") && ip.matches("[0-9a-fA-F:.]+")))) {
			return null;
		}
		try {
			return InetAddress.getByName(ip).getAddress();
		}
		catch (UnknownHostException ex) {
			return null;
		}
	}

	/** An address block such as {@code 203.0.113.0/24} or a single address. */
	record Cidr(byte[] network, int prefix) {

		static Cidr parse(String text) {
			String[] parts = text.trim().split("/", 2);
			byte[] network = literal(parts[0]);
			if (network == null) {
				throw new IllegalStateException("app.admin.allowed-ips: not an IP address or CIDR block: " + text);
			}
			int prefix = (parts.length == 2) ? Integer.parseInt(parts[1]) : network.length * 8;
			if (prefix < 0 || prefix > network.length * 8) {
				throw new IllegalStateException("app.admin.allowed-ips: bad prefix length: " + text);
			}
			return new Cidr(network, prefix);
		}

		boolean contains(byte[] address) {
			if (address.length != this.network.length) {
				return false;
			}
			for (int bit = 0; bit < this.prefix; bit++) {
				int mask = 0x80 >> (bit % 8);
				if ((address[bit / 8] & mask) != (this.network[bit / 8] & mask)) {
					return false;
				}
			}
			return true;
		}

	}

}
