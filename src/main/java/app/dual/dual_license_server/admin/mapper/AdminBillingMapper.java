package app.dual.dual_license_server.admin.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.admin.dto.request.PlanLimitsRequest;
import app.dual.dual_license_server.admin.dto.response.AdminBillingEventResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPaymentResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPlanResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPriceResponse;
import app.dual.dual_license_server.admin.dto.response.AdminRefundResponse;
import app.dual.dual_license_server.admin.dto.response.AdminStoreSubscriptionResponse;
import app.dual.dual_license_server.admin.dto.response.AdminSubscriptionResponse;
import app.dual.dual_license_server.admin.dto.response.BillingOwnerResponse;
import app.dual.dual_license_server.billing.BillingEvent;
import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Refund;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.common.PlanProperties;

/** Plans and prices for Theja Admin. */
@Mapper
public interface AdminBillingMapper {

	AdminPlanResponse toPlan(Plan plan);

	PlanProperties.Plan toLimits(PlanLimitsRequest limits);

	AdminPriceResponse toPrice(PlanPrice price);

	@Mapping(target = "provider", source = "source")
	@Mapping(target = "expiresAt", source = "currentPeriodEnd")
	AdminStoreSubscriptionResponse toStoreSubscription(Subscription subscription);

	@Mapping(target = "id", source = "subscription.id")
	AdminSubscriptionResponse toSubscription(Subscription subscription, BillingOwnerResponse owner);

	@Mapping(target = "id", source = "payment.id")
	AdminPaymentResponse toPayment(Payment payment, BillingOwnerResponse owner, long refundedAmount);

	/** {@code cancelPending}: the payment's subscription still has to be cancelled at Razorpay. */
	@Mapping(target = "razorpayCancelPending", expression = "java(cancelPending && Boolean.TRUE.equals(refund.planEnded()))")
	AdminRefundResponse toRefund(Refund refund, boolean cancelPending);

	/** {@code payload} is null for roles that may not see it. */
	@Mapping(target = "payload", source = "payload")
	AdminBillingEventResponse toEvent(BillingEvent event, String payload);

}
