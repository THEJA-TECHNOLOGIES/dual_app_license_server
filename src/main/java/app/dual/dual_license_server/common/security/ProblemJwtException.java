package app.dual.dual_license_server.common.security;

import org.springframework.security.oauth2.jwt.BadJwtException;

import app.dual.dual_license_server.common.exception.ErrorCode;

/**
 * A valid token refused for a reason the client should see (e.g. a suspended Business): the
 * entry point answers with this code instead of the generic 401.
 */
class ProblemJwtException extends BadJwtException {

	private final ErrorCode code;

	ProblemJwtException(ErrorCode code) {
		super(code.getTitle());
		this.code = code;
	}

	ErrorCode code() {
		return this.code;
	}

}
