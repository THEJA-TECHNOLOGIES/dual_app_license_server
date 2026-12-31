package app.dual.dual_license_server.billing.mapper;

import java.math.BigDecimal;
import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.billing.BillingPeriod;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.dto.response.BusinessBillingResponse;
import app.dual.dual_license_server.billing.dto.response.PaymentResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPlanResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPriceResponse;
import app.dual.dual_license_server.billing.dto.response.SubscriptionResponse;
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
	WebSubscriptionResponse toWebSubscription(User user, Subscription subscription, String planCode, String planName, boolean paid,
			PlanPrice price, Payment firstPayment, Payment lastPayment, long accountsUsed, PlanProperties.Plan limits);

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
