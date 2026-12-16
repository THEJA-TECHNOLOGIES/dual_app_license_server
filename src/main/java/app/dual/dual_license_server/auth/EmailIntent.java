package app.dual.dual_license_server.auth;

import io.swagger.v3.oas.annotations.media.Schema;

/** What the user asked for on the email screen; decides whether verifying a code may create a user. */
@Schema(description = "`SIGN_IN`: the email must have an account. `SIGN_UP`: the email must not have one; verifying the code creates it.")
public enum EmailIntent {

	SIGN_IN, SIGN_UP

}
