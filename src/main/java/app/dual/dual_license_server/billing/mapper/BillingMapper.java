package app.dual.dual_license_server.billing.mapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.billing.AutoRefund;
import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.dto.response.BusinessBillingResponse;
import app.dual.dual_license_server.billing.dto.response.PaymentResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPlanResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPriceResponse;
import app.dual.dual_license_server.billing.dto.response.SubscriptionResponse;
import app.dual.dual_license_server.billing.dto.response.WebPaymentResponse;
import app.dual.dual_license_server.billing.dto.response.WebPlanQuoteResponse;
import app.dual.dual_license_server.billing.dto.response.WebRefundResponse;
import app.dual.dual_license_server.billing.dto.response.WebSubscriptionResponse;
import app.dual.dual_license_server.business.Business;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.user.User;

/** Billing documents to API responses. */
@Mapper
public interface BillingMapper {

	PublicPlanResponse toPublicPlan(Plan plan, PublicPriceResponse monthly, PublicPriceResponse yearly);

	PublicPriceResponse toPublicPrice(PlanPrice price);

	SubscriptionResponse toSubscription(Subscription subscription);

	PaymentResponse toPayment(Payment payment);

	/** {@code subscription}, {@code price} and the payments are null on Free, and the last three for other sources than Razorpay. */
	@Mapping(target = "email", source = "user.email")
	@Mapping(target = "name", source = "user.displayName")
	@Mapping(target = "planCode", source = "planCode")
	@Mapping(target = "planName", source = "planName")
	@Mapping(target = "status", expression = "java(webStatus(paid, subscription))")
	@Mapping(target = "source", source = "subscription.source")
	@Mapping(target = "store", source = "subscription.store")
	@Mapping(target = "managementUrl", source = "subscription.managementUrl")
	@Mapping(target = "period", source = "subscription.period")
	@Mapping(target = "monthlyAmount", expression = "java(monthlyRupees(price))")
	@Mapping(target = "renewsOn", expression = "java(subscription == null || ends(subscription) ? null : subscription.currentPeriodEnd())")
	@Mapping(target = "endsOn", expression = "java(subscription != null && ends(subscription) ? subscription.currentPeriodEnd() : null)")
	@Mapping(target = "firstPaidOn", source = "firstPayment.paidAt")
	@Mapping(target = "paymentMethod", source = "lastPayment.method")
	@Mapping(target = "accountsUsed", source = "accountsUsed")
	@Mapping(target = "accountsLimit", expression = "java(limit(limits.maxLinkedAccounts()))")
	@Mapping(target = "devices", expression = "java(limit(limits.maxDevices()))")
	@Mapping(target = "canCancelWithRefund", source = "canCancelWithRefund")
	@Mapping(target = "refundableAmount", expression = "java(rupees(refundable))")
	@Mapping(target = "refund", source = "refund")
	@Mapping(target = "lastPayment", source = "latest")
	@Mapping(target = "scheduledPlanName", source = "scheduledPlanName")
	@Mapping(target = "scheduledOn", source = "scheduled.currentPeriodEnd")
	WebSubscriptionResponse toWebSubscription(User user, Subscription subscription, String planCode, String planName, boolean paid,
			PlanPrice price, Payment firstPayment, Payment lastPayment, long accountsUsed, PlanProperties.Plan limits,
			Boolean canCancelWithRefund, Long refundable, WebRefundResponse refund, WebPaymentResponse latest, String scheduledPlanName,
			Subscription scheduled);

	@Mapping(target = "dueToday", expression = "java(rupees(due))")
	@Mapping(target = "nextAmount", expression = "java(rupees(price.amount()))")
	@Mapping(target = "nextOn", source = "nextOn")
	WebPlanQuoteResponse toWebQuote(PlanPrice price, Long due, Instant nextOn);

	/** {@code next} is the price at the next renewal and {@code nextOn} its day, both null when the plan won't renew. */
	@Mapping(target = "planCode", source = "planCode")
	@Mapping(target = "planName", source = "planName")
	@Mapping(target = "amount", expression = "java(rupees(payment.amount()))")
	@Mapping(target = "paidOn", source = "payment.paidAt")
	@Mapping(target = "method", source = "payment.method")
	@Mapping(target = "nextAmount", expression = "java(nextOn == null || next == null ? null : rupees(next.amount()))")
	@Mapping(target = "nextOn", source = "nextOn")
	WebPaymentResponse toWebPayment(Payment payment, String planCode, String planName, PlanPrice next, Instant nextOn);

	/** {@code refunds} (never empty) are what {@code used} paid back. */
	@Mapping(target = "status", expression = "java(refundStatus(refunds))")
	@Mapping(target = "amount", expression = "java(rupees(refunds.stream().mapToLong(Refund::amount).sum()))")
	@Mapping(target = "planName", source = "planName")
	@Mapping(target = "paidOn", source = "used.paidOn")
	@Mapping(target = "requestedOn", source = "used.requestedAt")
	@Mapping(target = "finishedOn", expression = "java(finishedOn(refunds))")
	@Mapping(target = "refundTo", source = "method")
	@Mapping(target = "refundId", expression = "java(refundIds(refunds))")
	WebRefundResponse toWebRefund(AutoRefund used, List<Refund> refunds, String planName, String method);

	// The helpers below are @Named so MapStruct never uses them for another int or Subscription by itself.

	@Named("webStatus")
	default WebSubscriptionResponse.Status webStatus(boolean paid, Subscription subscription) {
		if (!paid) {
			return WebSubscriptionResponse.Status.FREE;
		}
		return (subscription != null && ends(subscription)) ? WebSubscriptionResponse.Status.CANCELLED : WebSubscriptionResponse.Status.ACTIVE;
	}

	/** Whether the plan ends with the paid period instead of renewing. */
	@Named("ends")
	default boolean ends(Subscription subscription) {
		return subscription.cancelAtPeriodEnd() || subscription.status() == Subscription.Status.CANCELLED
				|| subscription.status() == Subscription.Status.COMPLETED;
	}

	@Named("monthlyRupees")
	default BigDecimal monthlyRupees(PlanPrice price) {
		return (price == null || price.period() != BillingPeriod.MONTHLY || !"INR".equalsIgnoreCase(price.currency())) ? null
				: BigDecimal.valueOf(price.amount(), 2);
	}

	/** Minor units of INR. */
	@Named("rupees")
	default BigDecimal rupees(Long amount) {
		return (amount == null) ? null : BigDecimal.valueOf(amount, 2);
	}

	@Named("refundStatus")
	default WebRefundResponse.Status refundStatus(List<Refund> refunds) {
		if (refunds.stream().anyMatch(refund -> refund.status() == Refund.Status.FAILED)) {
			return WebRefundResponse.Status.FAILED;
		}
		return refunds.stream().allMatch(refund -> refund.status() == Refund.Status.PROCESSED) ? WebRefundResponse.Status.REFUNDED
				: WebRefundResponse.Status.PROCESSING;
	}

	/** Null while it is processing. */
	@Named("finishedOn")
	default Instant finishedOn(List<Refund> refunds) {
		return (refundStatus(refunds) == WebRefundResponse.Status.PROCESSING) ? null
				: refunds.stream().map(Refund::processedAt).filter(at -> at != null).max(Instant::compareTo).orElse(null);
	}

	@Named("refundIds")
	default String refundIds(List<Refund> refunds) {
		return refunds.stream().map(Refund::razorpayRefundId).collect(Collectors.joining(", "));
	}

	/** Null for unlimited (-1). */
	@Named("limit")
	default Integer limit(int limit) {
		return (limit < 0) ? null : limit;
	}

	@Mapping(target = "planCode", source = "business.planCode")
	@Mapping(target = "seats", source = "business.seats")
	@Mapping(target = "businessStatus", source = "business.status")
	@Mapping(target = "period", source = "subscription.period")
	@Mapping(target = "status", source = "subscription.status")
	@Mapping(target = "currentPeriodEnd", source = "subscription.currentPeriodEnd")
	@Mapping(target = "cancelAtPeriodEnd", source = "subscription.cancelAtPeriodEnd")
	@Mapping(target = "gstin", source = "business.gstin")
	@Mapping(target = "scheduledSeats", source = "subscription.scheduledSeats")
	@Mapping(target = "scheduledAt", source = "subscription.scheduledAt")
	@Mapping(target = "pendingSeats", source = "pendingSeats")
	@Mapping(target = "pendingApproval", expression = "java(pendingSeats != null)")
	BusinessBillingResponse toBusinessBilling(Business business, Subscription subscription, List<PaymentResponse> payments,
			String updatePaymentUrl, Integer pendingSeats);

}
