package app.dual.dual_license_server.admin.mapper;

import org.mapstruct.Mapper;

import app.dual.dual_license_server.admin.dto.request.PlanLimitsRequest;
import app.dual.dual_license_server.admin.dto.response.AdminPlanResponse;
import app.dual.dual_license_server.admin.dto.response.AdminPriceResponse;
import app.dual.dual_license_server.billing.Plan;
import app.dual.dual_license_server.billing.PlanPrice;
import app.dual.dual_license_server.common.PlanProperties;

/** Plans and prices for Theja Admin. */
@Mapper
public interface AdminBillingMapper {

	AdminPlanResponse toPlan(Plan plan);

	PlanProperties.Plan toLimits(PlanLimitsRequest limits);

	AdminPriceResponse toPrice(PlanPrice price);

}
