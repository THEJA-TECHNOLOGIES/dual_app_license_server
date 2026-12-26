package app.dual.dual_license_server.user.mapper;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.billing.Subscription;
import app.dual.dual_license_server.business.dto.response.BusinessSummaryResponse;
import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.license.mapper.LicenseMapper;
import app.dual.dual_license_server.user.User;
import app.dual.dual_license_server.user.dto.response.AccountDeletionSummaryResponse;
import app.dual.dual_license_server.user.dto.response.AccountDeletionSummaryResponse.BillingSource;
import app.dual.dual_license_server.user.dto.response.MeResponse;

@Mapper(uses = LicenseMapper.class)
public interface UserMapper {

	@Mapping(target = "id", source = "user.id")
	@Mapping(target = "console2fa", expression = "java(business == null ? null : Boolean.TRUE.equals(user.consoleTotpEnabled()))")
	@Mapping(target = "appLock", expression = "java(Boolean.TRUE.equals(limits.appLock()))")
	MeResponse toMe(User user, Plan limits, BusinessSummaryResponse business);

	/** {@code subscription} is the one behind the user's plan, or null. */
	@Mapping(target = "email", source = "user.email")
	@Mapping(target = "planCode", source = "planCode")
	@Mapping(target = "period", source = "subscription.period")
	@Mapping(target = "billingSource", source = "subscription", qualifiedByName = "billingSource")
	AccountDeletionSummaryResponse toDeletionSummary(User user, String planCode, String planName, Subscription subscription,
			long linkedAccounts, long devices);

	@Named("billingSource")
	default BillingSource billingSource(Subscription subscription) {
		if (subscription == null) {
			return null;
		}
		return switch (subscription.source()) {
			case RAZORPAY -> BillingSource.RAZORPAY;
			case COMPLIMENTARY -> BillingSource.COMPLIMENTARY;
			case REVENUECAT -> switch (String.valueOf(subscription.store())) {
				case "APP_STORE", "MAC_APP_STORE" -> BillingSource.APP_STORE;
				case "PLAY_STORE" -> BillingSource.PLAY_STORE;
				default -> null;
			};
		};
	}

}
