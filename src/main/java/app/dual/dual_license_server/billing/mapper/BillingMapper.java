package app.dual.dual_license_server.billing.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import app.dual.dual_license_server.billing.Payment;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.billing.dto.response.BusinessBillingResponse;
import app.dual.dual_license_server.billing.dto.response.PaymentResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPlanResponse;
import app.dual.dual_license_server.billing.dto.response.PublicPriceResponse;
import app.dual.dual_license_server.billing.dto.response.SubscriptionResponse;
import app.dual.dual_license_server.business.Business;

/** Billing documents to API responses. */
@Mapper
public interface BillingMapper {

	PublicPlanResponse toPublicPlan(Plan plan, PublicPriceResponse monthly, PublicPriceResponse yearly);

	PublicPriceResponse toPublicPrice(PlanPrice price);

	SubscriptionResponse toSubscription(Subscription subscription);

	PaymentResponse toPayment(Payment payment);

	@Mapping(target = "planCode", source = "business.planCode")
	@Mapping(target = "seats", source = "business.seats")
	@Mapping(target = "businessStatus", source = "business.status")
	@Mapping(target = "period", source = "subscription.period")
	@Mapping(target = "status", source = "subscription.status")
	@Mapping(target = "currentPeriodEnd", source = "subscription.currentPeriodEnd")
	@Mapping(target = "cancelAtPeriodEnd", source = "subscription.cancelAtPeriodEnd")
	@Mapping(target = "billingEmail", source = "business.billingEmail")
	@Mapping(target = "gstin", source = "business.gstin")
	@Mapping(target = "scheduledSeats", source = "subscription.scheduledSeats")
	@Mapping(target = "scheduledAt", source = "subscription.scheduledAt")
	@Mapping(target = "pendingSeats", source = "pendingSeats")
	@Mapping(target = "pendingApproval", expression = "java(pendingSeats != null)")
	BusinessBillingResponse toBusinessBilling(Business business, Subscription subscription, List<PaymentResponse> payments,
			String updatePaymentUrl, Integer pendingSeats);

}
