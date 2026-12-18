package app.dual.dual_license_server.notification;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import reactor.core.publisher.Mono;

import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.device.Device.Platform;

/** Test sender: remembers what would have been emailed instead of sending it. */
public final class CapturingEmailSender implements EmailSender {

	private final Map<String, String> lastCode = new ConcurrentHashMap<>();

	private final Map<String, Integer> sent = new ConcurrentHashMap<>();

	private final List<String> welcomed = new CopyOnWriteArrayList<>();

	private final List<String> deviceAlerts = new CopyOnWriteArrayList<>();

	private final Set<String> failing = ConcurrentHashMap.newKeySet();

	private final Map<String, String> lastInviteToken = new ConcurrentHashMap<>();

	private final Map<String, String> staffInvites = new ConcurrentHashMap<>();

	/** Makes sending a code to {@code email} fail, as an unreachable provider would. */
	public void failFor(String email) {
		this.failing.add(email);
	}

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		if (this.failing.contains(email)) {
			return Mono.error(new IllegalStateException("provider down"));
		}
		return Mono.fromRunnable(() -> {
			this.lastCode.put(email, code);
			this.sent.merge(email, 1, Integer::sum);
		});
	}

	@Override
	public Mono<Void> sendWelcome(String email) {
		return Mono.fromRunnable(() -> this.welcomed.add(email));
	}

	@Override
	public Mono<Void> sendNewDeviceAlert(String email, Platform platform, String model) {
		return Mono.fromRunnable(() -> this.deviceAlerts.add(email));
	}

	@Override
	public Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			String token, Instant expiresAt) {
		return Mono.fromRunnable(() -> this.lastInviteToken.put(email, token));
	}

	public String lastInviteToken(String email) {
		return this.lastInviteToken.get(email);
	}

	public String lastCode(String email) {
		return this.lastCode.get(email);
	}

	public int sentCount(String email) {
		return this.sent.getOrDefault(email, 0);
	}

	public long welcomeCount(String email) {
		return this.welcomed.stream().filter(email::equals).count();
	}

	public long deviceAlertCount(String email) {
		return this.deviceAlerts.stream().filter(email::equals).count();
	}

	@Override
	public Mono<Void> sendStaffInvite(String email, String name, String consoleUrl) {
		return Mono.fromRunnable(() -> this.staffInvites.put(email, consoleUrl));
	}

	/** The console URL in the last Theja Admin invite to {@code email}, or null. */
	public String staffInviteUrl(String email) {
		return this.staffInvites.get(email);
	}

}
