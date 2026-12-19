package app.dual.dual_license_server.billing;

/** How often a price is charged; {@link #razorpay()} is Razorpay's plan period. */
public enum BillingPeriod {

	MONTHLY("monthly"), YEARLY("yearly");

	private final String razorpay;

	BillingPeriod(String razorpay) {
		this.razorpay = razorpay;
	}

	public String razorpay() {
		return this.razorpay;
	}

	/** The period for a Razorpay plan period, or null for any other (weekly, daily). */
	public static BillingPeriod fromRazorpay(String period) {
		for (BillingPeriod value : values()) {
			if (value.razorpay.equals(period)) {
				return value;
			}
		}
		return null;
	}

}
