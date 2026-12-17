package app.dual.dual_license_server.auth;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * What the user chose in the app: sign in to an existing account, or create one. Decides
 * whether a user may be created; signing in never creates one.
 */
@Schema(description = "`SIGN_IN`: the account must exist. `SIGN_UP`: the account must not exist; it is created.")
public enum SignInIntent {

	SIGN_IN, SIGN_UP

}
