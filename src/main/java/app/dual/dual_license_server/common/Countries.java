package app.dual.dual_license_server.common;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;

/** ISO 3166-1 alpha-2 country codes and their English names, from the JDK. */
public final class Countries {

	private static final Set<String> CODES = Set.of(Locale.getISOCountries());

	/** Lower-case English name to code. */
	private static final Map<String, String> CODES_BY_NAME = new HashMap<>();

	static {
		CODES.forEach(code -> CODES_BY_NAME.put(name(code).toLowerCase(Locale.ROOT), code));
	}

	private Countries() {
	}

	/** The code in upper case; 400 with a field error on {@code countryCode} when it is not a real one. */
	public static String normalizeCode(String code) {
		String upper = code.trim().toUpperCase(Locale.ROOT);
		if (!CODES.contains(upper)) {
			throw new ApiException(ErrorCode.BAD_REQUEST, "Invalid request content.").with("errors",
					List.of(Map.of("field", "countryCode", "message", "must be an ISO 3166-1 alpha-2 code")));
		}
		return upper;
	}

	/** The full English name, e.g. {@code India} for {@code IN}. */
	public static String name(String code) {
		return Locale.of("", code).getDisplayCountry(Locale.ENGLISH);
	}

	/** The code for free text holding a code or an English name (any case); null when nothing matches. */
	public static String codeFor(String countryText) {
		if (countryText == null) {
			return null;
		}
		String text = countryText.trim();
		String upper = text.toUpperCase(Locale.ROOT);
		return CODES.contains(upper) ? upper : CODES_BY_NAME.get(text.toLowerCase(Locale.ROOT));
	}

}
