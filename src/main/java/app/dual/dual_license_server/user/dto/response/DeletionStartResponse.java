package app.dual.dual_license_server.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "The deletion code is on its way.")
public record DeletionStartResponse(
		@Schema(description = "True when the user signs in with Apple and the server holds no Apple token to revoke: ask Apple for a fresh `authorizationCode` and send it as `appleAuthorizationCode` with the confirm.", example = "false") boolean appleAuthorizationNeeded) {
}
