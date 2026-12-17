package app.dual.dual_license_server.auth;

/** A matched code: the normalized email and the intent the code was requested with. */
public record VerifiedEmail(String email, SignInIntent intent) {

	public boolean maySignUp() {
		return this.intent == SignInIntent.SIGN_UP;
	}

}
