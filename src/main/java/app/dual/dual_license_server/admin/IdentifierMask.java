package app.dual.dual_license_server.admin;

import java.util.Set;

/**
 * How staff see linked-account identifiers: a phone number keeps its country code and last 3
 * digits ({@code +91 ••••• ••118}); anything else its first 2 characters ({@code su•••••}).
 */
final class IdentifierMask {

	private static final String DOT = "•";

	/** Two-digit country codes; 1 and 7 are one digit, every other code three (ITU E.164). */
	private static final Set<String> TWO_DIGIT = Set.of("20", "27", "30", "31", "32", "33", "34", "36", "39", "40", "41", "43",
			"44", "45", "46", "47", "48", "49", "51", "52", "53", "54", "55", "56", "57", "58", "60", "61", "62", "63", "64", "65",
			"66", "81", "82", "84", "86", "90", "91", "92", "93", "94", "95", "98");

	private IdentifierMask() {
	}

	static String mask(String identifier) {
		if (identifier == null) {
			return null;
		}
		String compact = identifier.replaceAll("[\\s()-]", "");
		if (compact.matches("\\+\\d{8,15}")) {
			String digits = compact.substring(1);
			int codeLength = (digits.startsWith("1") || digits.startsWith("7")) ? 1 : TWO_DIGIT.contains(digits.substring(0, 2)) ? 2 : 3;
			String national = digits.substring(codeLength);
			int hidden = national.length() - 3;
			String dots = (hidden > 2) ? DOT.repeat(hidden - 2) + " " + DOT.repeat(2) : DOT.repeat(Math.max(hidden, 0));
			return "+" + digits.substring(0, codeLength) + " " + dots + national.substring(national.length() - 3);
		}
		return (identifier.length() <= 2) ? DOT.repeat(identifier.length())
				: identifier.substring(0, 2) + DOT.repeat(identifier.length() - 2);
	}

}
