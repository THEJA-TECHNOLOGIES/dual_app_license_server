package app.dual.dual_license_server.notification;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Currency;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import app.dual.dual_license_server.admin.StaffRole;
import app.dual.dual_license_server.business.BusinessRole;
import app.dual.dual_license_server.common.TestAccounts;
import app.dual.dual_license_server.device.Device.Platform;
import app.dual.dual_license_server.user.UserActivityDay;

/**
 * Sends email over SMTP ({@code spring.mail.*}) with the HTML templates in
 * {@code templates/<name>.html}. Each {@code ${key}} is replaced with its HTML-escaped value; a
 * key without a value fails the send (logged with the template and key, never the values).
 * Active only when {@code spring.mail.host} is set. Test addresses ({@link TestAccounts}) are never emailed.
 */
@Slf4j
@Component
@ConditionalOnExpression("!'${spring.mail.host:}'.isBlank()")
public class SmtpEmailSender implements EmailSender {

	private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([A-Za-z]+)}");

	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a 'IST'", Locale.ENGLISH);

	/** The value that holds the link, per invite template. */
	private static final Map<String, String> INVITE_LINKS = Map.of("member-invite", "actionUrl", "business-owner-invite", "inviteUrl",
			"staff-invite", "signInUrl");

	private final JavaMailSender mail;

	private final MailProperties properties;

	private final String from;

	private final Clock clock;

	private final TestAccounts testAccounts;

	private final Map<String, String> templates = new ConcurrentHashMap<>();

	public SmtpEmailSender(JavaMailSender mail, MailProperties properties, @Value("${spring.mail.username:}") String username,
			Clock clock, TestAccounts testAccounts) {
		this.mail = mail;
		this.properties = properties;
		this.from = StringUtils.hasText(properties.from()) ? properties.from() : username;
		this.clock = clock;
		this.testAccounts = testAccounts;
	}

	@Override
	public Mono<Void> sendSignInCode(String email, String code) {
		return send(email, "Your Dual App sign-in code: " + code, "sign-in-code", Map.of("code", code, "expiresMinutes", "10"));
	}

	@Override
	public Mono<Void> sendWelcome(String email, String displayName) {
		return send(email, "Welcome to Dual App", "welcome", Map.of("displayName", text(displayName)));
	}

	@Override
	public Mono<Void> sendNewDeviceAlert(String email, String displayName, Platform platform, String model, long devicesUsed,
			int maxDevices, Instant signedInAt) {
		String device = deviceName(platform, model);
		return send(email, "New sign-in on " + device, "new-device",
				Map.of("displayName", text(displayName), "deviceName", device, "platform", platformName(platform), "signedInAt",
						format(signedInAt), "devicesUsed", Long.toString(devicesUsed), "maxDevices",
						(maxDevices < 0) ? "unlimited" : Integer.toString(maxDevices)));
	}

	@Override
	public Mono<Void> sendBusinessInvite(String email, String businessName, String inviterName, BusinessRole role,
			List<String> workspaceNames, String token, Instant expiresAt) {
		String inviter = StringUtils.hasText(inviterName) ? inviterName : businessName;
		Map<String, String> values = new HashMap<>(Map.of("email", email, "businessName", businessName, "inviterName", inviter,
				"roleName", roleName(role), "workspaceNames", workspaceNames.isEmpty() ? "None yet" : String.join(", ", workspaceNames),
				"expiresAt", format(expiresAt)));
		if (role != null) {
			// Owner, Admin and Billing join from the Business console (Billing never uses the app).
			values.putAll(Map.of("actionUrl", this.properties.consoleUrl() + "/invite/" + token, "actionText", "Open the invite",
					"stepOneTitle", "Open the invite", "stepOneText", "In the Dual App Business console.", "stepTwoText",
					"Sign in with this email, " + email + "."));
		}
		else {
			values.putAll(Map.of("actionUrl", this.properties.siteUrl() + "/invite/?token=" + token, "actionText", "Get Dual App",
					"stepOneTitle", "Install Dual App", "stepOneText", "On your phone or computer.", "stepTwoText",
					"Use this email, " + email + ". Google or Apple with it works too."));
		}
		return send(email, inviter + " invited you to " + businessName + " on Dual App", "member-invite", values);
	}

	@Override
	public Mono<Void> sendOwnerInvite(String email, String ownerName, String businessName, String planCode, int seats, String token,
			Instant expiresAt) {
		return send(email, "Set up " + businessName + " on Dual App", "business-owner-invite",
				Map.of("email", email, "ownerName", text(ownerName), "businessName", businessName, "planName", planName(planCode),
						"seats", Integer.toString(seats), "billingCycle", "Monthly", "inviteUrl",
						this.properties.consoleUrl() + "/invite/" + token, "expiresAt", format(expiresAt)));
	}

	@Override
	public Mono<Void> sendSignedOutForSafety(String email, String displayName, Platform platform, String model, Instant revokedAt) {
		String device = deviceName(platform, model);
		return send(email, "We signed you out of Dual App on " + device, "signed-out-for-safety",
				Map.of("displayName", text(displayName), "deviceName", device, "revokedAt", format(revokedAt)));
	}

	@Override
	public Mono<Void> sendAccountDeleted(String email, String displayName, Instant deletedAt, boolean storeSubscriptionActive) {
		return send(email, "Your Dual App account is deleted", "account-deleted",
				Map.of("displayName", text(displayName), "deletedAt", format(deletedAt), "storeNote", storeSubscriptionActive
						? "Cancel your subscription in the App Store / Google Play to stop being charged." : ""));
	}

	@Override
	public Mono<Void> sendDeletionRequest(String to, String businessName, String businessId, String reason, Instant requestedAt) {
		return send(to, "Deletion requested: " + businessName, "business-deletion-request",
				Map.of("businessName", businessName, "businessId", businessId, "reason", reason, "requestedAt", format(requestedAt)));
	}

	@Override
	public Mono<Void> sendDeletionCancelled(String to, String businessName, String businessId, Instant cancelledAt) {
		return send(to, "Deletion request cancelled: " + businessName, "business-deletion-cancelled",
				Map.of("businessName", businessName, "businessId", businessId, "cancelledAt", format(cancelledAt)));
	}

	@Override
	public Mono<Void> sendBusinessDeletionCode(String email, String businessName, String code) {
		return send(email, "Your code to delete " + businessName + ": " + code, "business-deletion-code",
				Map.of("businessName", businessName, "code", code, "expiresMinutes", "10"));
	}

	@Override
	public Mono<Void> sendStaffInvite(String email, String name, StaffRole role, String inviterName, String consoleUrl) {
		return send(email, "You're invited to Theja Admin", "staff-invite",
				Map.of("name", text(name), "email", email, "roleName", staffRoleName(role), "inviterName",
						StringUtils.hasText(inviterName) ? inviterName : "Theja", "signInUrl", consoleUrl));
	}

	@Override
	public Mono<Void> sendPlanActivated(String email, String displayName, String planName, Long amount, String currency,
			String billedVia, boolean yearly, int maxAccounts, int maxDevices, Instant renewsAt, String manageUrl) {
		return send(email, "You're on " + planName, "plan-activated",
				Map.of("displayName", text(displayName), "planName", planName, "price", price(amount, currency, billedVia, yearly), "maxAccounts",
						limit(maxAccounts), "maxDevices", limit(maxDevices), "renewalDate", date(renewsAt), "billedVia", billedVia,
						"manageHint", "at " + manageUrl));
	}

	@Override
	public Mono<Void> sendComplimentaryGranted(String email, String displayName, String planName, String accessType,
			Instant validUntil, int maxAccounts, int maxDevices) {
		String expiryText = (validUntil == null) ? "Never (Lifetime)" : date(validUntil);
		return send(email, "You received a complimentary " + planName + " subscription", "complimentary-granted",
				Map.of("displayName", text(displayName), "planName", planName, "accessType", accessType, "validUntil", expiryText,
						"maxAccounts", limit(maxAccounts), "maxDevices", limit(maxDevices)));
	}

	@Override
	public Mono<Void> sendPlanChanged(String email, String displayName, String oldPlanName, int oldMaxAccounts, String newPlanName,
			int maxAccounts, int maxDevices, Long amount, String currency, String billedVia, boolean yearly, Instant renewsAt) {
		return send(email, "Your plan changed to " + newPlanName, "plan-changed",
				Map.of("displayName", text(displayName), "oldPlanName", oldPlanName, "oldMaxAccounts", limit(oldMaxAccounts),
						"newPlanName", newPlanName, "maxAccounts", limit(maxAccounts), "maxDevices", limit(maxDevices), "price",
						price(amount, currency, billedVia, yearly), "renewalDate", date(renewsAt)));
	}

	@Override
	public Mono<Void> sendStoreBillingIssue(String email, String displayName, String planName, String storeName, Instant graceEndsAt,
			String storeManageUrl) {
		return send(email, "There's a problem with your " + storeName + " payment", "store-billing-issue",
				Map.of("displayName", text(displayName), "planName", planName, "storeName", storeName, "graceEndDate",
						date(graceEndsAt), "storeManageUrl", storeManageUrl));
	}

	@Override
	public Mono<Void> sendPaymentReceipt(String email, String displayName, String planName, boolean yearly, long amount,
			String currency, Instant paidAt, Instant periodStart, Instant periodEnd, String paymentMethod, String receiptNumber,
			String manageUrl) {
		return send(email, "Receipt for your Dual App payment", "payment-receipt",
				Map.ofEntries(Map.entry("displayName", text(displayName)), Map.entry("planName", planName),
						Map.entry("period", yearly ? "yearly" : "monthly"), Map.entry("amount", money(amount, currency)),
						Map.entry("paidAt", date(paidAt)), Map.entry("periodStart", date(periodStart)),
						Map.entry("periodEnd", date(periodEnd)), Map.entry("nextChargeDate", date(periodEnd)),
						Map.entry("paymentMethod", paymentMethod(paymentMethod)), Map.entry("receiptNumber", receiptNumber),
						Map.entry("manageUrl", manageUrl)));
	}

	@Override
	public Mono<Void> sendPaymentFailed(String email, String displayName, String planName, long amount, String currency,
			Instant nextChargeAt, boolean halted, String manageUrl) {
		return send(email, "Your Dual App payment didn't go through", "payment-failed",
				Map.of("displayName", text(displayName), "planName", planName, "amount", money(amount, currency), "retryNote",
						halted ? "We couldn't charge your payment after several tries, so " + planName + " is paused."
								: (nextChargeAt == null) ? "We'll try again over the next few days."
										: "We'll try again on " + date(nextChargeAt) + ".",
						"manageUrl", manageUrl));
	}

	@Override
	public Mono<Void> sendSubscriptionCancelled(String email, String displayName, String planName, Instant endsAt,
			String manageUrl) {
		return send(email, "Your " + planName + " plan is cancelled", "subscription-cancelled",
				Map.of("displayName", text(displayName), "planName", planName, "endDate", date(endsAt), "manageUrl", manageUrl));
	}

	@Override
	public Mono<Void> sendBackToFree(String email, String displayName, String oldPlanName, Long lockedCount,
			String freeAccounts, int freeDevices) {
		if (lockedCount == null) {
			return send(email, "You're back on Free", "back-to-free-business",
					Map.of("displayName", text(displayName), "oldPlanName", oldPlanName, "freeAccounts", freeAccounts, "freeDevices",
							limit(freeDevices)));
		}
		return send(email, "You're back on Free", "back-to-free", Map.of("displayName", text(displayName), "oldPlanName",
				oldPlanName, "lockedCount", Long.toString(lockedCount), "freeAccounts", freeAccounts, "freeDevices",
				limit(freeDevices)));
	}

	/** The template with every placeholder filled: the shared values, then {@code values}. */
	String render(String template, Map<String, String> values) {
		Map<String, String> all = new HashMap<>();
		all.put("logoUrl", this.properties.logoUrl());
		all.put("supportUrl", this.properties.supportUrl());
		all.put("privacyUrl", this.properties.privacyUrl());
		all.put("termsUrl", this.properties.termsUrl());
		all.put("openAppUrl", this.properties.openAppUrl());
		all.put("downloadUrl", this.properties.downloadUrl());
		all.put("devicesUrl", this.properties.devicesUrl());
		all.put("pricingUrl", this.properties.pricingUrl());
		all.put("year", Integer.toString(ZonedDateTime.now(this.clock.withZone(UserActivityDay.ACTIVITY_ZONE)).getYear()));
		all.putAll(values);
		Matcher matcher = PLACEHOLDER.matcher(this.templates.computeIfAbsent(template, SmtpEmailSender::load));
		StringBuilder html = new StringBuilder();
		while (matcher.find()) {
			String value = all.get(matcher.group(1));
			if (value == null) {
				log.error("Email template {} has no value for {}", template, matcher.group(1));
				throw new IllegalStateException("Email template " + template + " has no value for " + matcher.group(1));
			}
			matcher.appendReplacement(html, Matcher.quoteReplacement(HtmlUtils.htmlEscape(value)));
		}
		matcher.appendTail(html);
		return html.toString();
	}

	@Override
	public Mono<Void> sendRefundProcessed(String email, String displayName, long amount, String currency, String paymentMethod,
			String refundId, String receiptNumber, Instant refundedAt, String currentPlanName) {
		String refunded = money(amount, currency);
		return send(email, "Your refund of " + refunded + " is on its way", "refund-processed",
				Map.of("displayName", text(displayName), "refundAmount", refunded, "paymentMethod", paymentMethod(paymentMethod),
						"refundId", refundId, "receiptNumber", receiptNumber, "refundedAt", date(refundedAt), "currentPlanName",
						currentPlanName));
	}

	@Override
	public Mono<Void> sendRefundRequest(String to, String businessName, String businessId, String requester, long amount,
			String currency, Instant paidAt, String razorpayPaymentId, String razorpayInvoiceId, String reason) {
		return send(to, "Refund requested: " + businessName, "refund-request",
				Map.of("businessName", businessName, "businessId", businessId, "requester", requester, "amount", money(amount, currency),
						"paidAt", date(paidAt), "razorpayPaymentId", razorpayPaymentId, "razorpayInvoiceId",
						StringUtils.hasText(razorpayInvoiceId) ? razorpayInvoiceId : "-", "reason", reason));
	}

	@Override
	public Mono<Void> sendStaffStepUpCode(String email, String name, String code) {
		return send(email, "Your Theja Admin confirmation code: " + code, "staff-step-up-code",
				Map.of("name", text(name), "email", email, "code", code, "expiresMinutes", "10"));
	}

	@Override
	public Mono<Void> sendStaffTotpReset(String email, String name, String resetBy, Instant resetAt) {
		return send(email, "Your Theja Admin two-step sign-in was reset", "staff-totp-reset",
				Map.of("name", text(name), "email", email, "resetBy", text(resetBy), "resetAt", format(resetAt), "signInUrl",
						this.properties.siteUrl() + "/admin"));
	}

	private Mono<Void> send(String to, String subject, String template, Map<String, String> values) {
		if (this.testAccounts.isTest(to)) {
			return Mono.fromRunnable(() -> logInstead(to, template, values));
		}
		return Mono.fromCallable(() -> render(template, values)).flatMap(html -> deliver(to, subject, html));
	}

	/** A test address: nothing is sent; an invite's link is logged (EmailCodeService logs the codes). */
	private static void logInstead(String to, String template, Map<String, String> values) {
		log.info("[TEST-MAIL] skipped {} {}", template, to);
		if (INVITE_LINKS.containsKey(template)) {
			log.info("[INVITE] {} {}", to, values.get(INVITE_LINKS.get(template)));
		}
	}

	private Mono<Void> deliver(String to, String subject, String html) {
		// JavaMailSender talks SMTP with blocking I/O, so it runs off the event loop.
		return Mono.<Void>fromRunnable(() -> {
			try {
				MimeMessage message = this.mail.createMimeMessage();
				MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
				helper.setFrom(this.from);
				helper.setTo(to);
				helper.setSubject(subject);
				helper.setText(html, true);
				this.mail.send(message);
			}
			catch (MessagingException ex) {
				throw new IllegalStateException("Could not build the email", ex);
			}
		}).subscribeOn(Schedulers.boundedElastic());
	}

	private static String load(String template) {
		try (InputStream in = new ClassPathResource("templates/" + template + ".html").getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Missing email template " + template, ex);
		}
	}

	private String format(Instant instant) {
		return DATE_TIME.format(instant.atZone(UserActivityDay.ACTIVITY_ZONE));
	}

	/** A day in IST, e.g. 19 Dec 2026; "-" when unknown. */
	private static String date(Instant instant) {
		return (instant == null) ? "-" : DATE.format(instant.atZone(UserActivityDay.ACTIVITY_ZONE));
	}

	/** Minor units as money: en-IN for INR (₹50.00), en-US otherwise. */
	static String money(long minor, String currency) {
		Currency unit = Currency.getInstance(currency);
		NumberFormat format = NumberFormat.getCurrencyInstance("INR".equals(currency) ? Locale.of("en", "IN") : Locale.US);
		format.setCurrency(unit);
		return format.format(BigDecimal.valueOf(minor, Math.max(unit.getDefaultFractionDigits(), 0)));
	}

	/** The price per period, or "via <store>" when the store charges (no price known here). */
	private static String price(Long minor, String currency, String billedVia, boolean yearly) {
		if (minor == null) {
			return "via " + billedVia;
		}
		return money(minor, currency) + (yearly ? " / year" : " / month");
	}

	/** Razorpay's method as shown on a receipt; "Razorpay" only when it sent none. */
	private static String paymentMethod(String method) {
		if (!StringUtils.hasText(method)) {
			return "Razorpay";
		}
		return switch (method) {
			case "card" -> "Card";
			case "upi" -> "UPI";
			case "netbanking" -> "Net banking";
			case "wallet" -> "Wallet";
			case "emandate" -> "eMandate";
			default -> method;
		};
	}

	private static String limit(int value) {
		return (value < 0) ? "Unlimited" : Integer.toString(value);
	}

	private static String text(String value) {
		return StringUtils.hasText(value) ? value : "there";
	}

	static String platformName(Platform platform) {
		return switch (platform) {
			case ANDROID -> "Android";
			case IOS -> "iOS";
			case WINDOWS -> "Windows";
			case MACOS -> "macOS";
			case WEB -> "Web";
			default -> platform.name();
		};
	}

	private static String deviceName(Platform platform, String model) {
		return StringUtils.hasText(model) ? model : platformName(platform);
	}

	private static String roleName(BusinessRole role) {
		if (role == null) {
			return "Member";
		}
		return switch (role) {
			case OWNER -> "Owner";
			case ADMIN -> "Admin";
			case BILLING -> "Billing";
		};
	}

	private static String staffRoleName(StaffRole role) {
		return switch (role) {
			case OWNER -> "Owner";
			case SUPPORT -> "Support";
			case FINANCE -> "Finance";
			case VIEWER -> "Viewer";
		};
	}

	/** {@code business-plus} → {@code Business Plus}. */
	static String planName(String planCode) {
		StringBuilder name = new StringBuilder();
		for (String part : planCode.split("-")) {
			if (!part.isEmpty()) {
				name.append(name.isEmpty() ? "" : " ").append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
			}
		}
		return name.toString();
	}

}
