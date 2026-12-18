package app.dual.dual_license_server.common.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code String} controller parameter that receives the caller's IP (for rate limits),
 * filled by {@link ClientAddressArgumentResolver}. Hidden from the OpenAPI document.
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ClientAddress {

	/** Reactor context key holding the caller's IP for every request (for the audit log). */
	String CONTEXT_KEY = "clientAddress";

}
