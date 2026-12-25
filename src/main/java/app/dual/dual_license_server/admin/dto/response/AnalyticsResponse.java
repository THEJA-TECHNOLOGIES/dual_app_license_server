package app.dual.dual_license_server.admin.dto.response;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "One analytics tab. Days are IST. Billing figures are in paise (INR) and null for roles other than OWNER and FINANCE.")
public record AnalyticsResponse(@Schema(example = "growth") String tab, LocalDate from, LocalDate to,
		@Schema(description = "`day`, `week` (period = the Monday) or `month` (period = `yyyy-MM`).", example = "day") String groupBy,
		@Schema(description = "The filters given.") Map<String, String> filters,
		@Schema(description = "Each given filter that some figures don't support, with those figures.") Map<String, List<String>> ignoredFilters,
		@Schema(description = "Single numbers by name; null when not available (billing figures for SUPPORT and VIEWER, or nothing to divide by).") Map<String, Object> metrics,
		@Schema(description = "Series by name: rows of `{period, value}` or `{period, <keys>}` (funnel rows use `step`).") Map<String, List<Map<String, Object>>> series) {
}
