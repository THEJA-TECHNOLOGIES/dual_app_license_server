package app.dual.dual_license_server.linkedaccount.mapper;

import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.business.Workspace;
import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.dto.response.BusinessLinkedAccountResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountResponse;
import app.dual.dual_license_server.linkedaccount.dto.response.SyncWorkspaceResponse;

@Mapper
public interface LinkedAccountMapper {

	/** A live item with its identifier decrypted, or a tombstone ({@code id, version, deletedAt}); {@code locked} is null for Personal. */
	default LinkedAccountResponse toResponse(LinkedAccount account, Boolean locked, @Context DataCipher cipher) {
		return (account.deletedAt() != null) ? toTombstone(account) : toLive(account, locked, cipher);
	}

	@Mapping(target = "identifier", source = "account.identifierEnc", qualifiedByName = "decrypt")
	LinkedAccountResponse toLive(LinkedAccount account, Boolean locked, @Context DataCipher cipher);

	@BeanMapping(ignoreByDefault = true)
	@Mapping(target = "id", source = "id")
	@Mapping(target = "version", source = "version")
	@Mapping(target = "deletedAt", source = "deletedAt")
	LinkedAccountResponse toTombstone(LinkedAccount account);

	@Mapping(target = "identifier", source = "account.identifierEnc", qualifiedByName = "decrypt")
	@Mapping(target = "id", source = "account.id")
	@Mapping(target = "color", source = "account.color")
	BusinessLinkedAccountResponse toBusiness(LinkedAccount account, String workspaceName, String addedByName, long devicesUsing,
			boolean locked, @Context DataCipher cipher);

	@Mapping(target = "id", source = "workspace.id")
	@Mapping(target = "name", source = "workspace.name")
	@Mapping(target = "color", source = "workspace.color")
	SyncWorkspaceResponse toSyncWorkspace(Workspace workspace, String myRole, long linkedAccountCount, boolean locked);

	@Named("decrypt")
	default String decrypt(String identifierEnc, @Context DataCipher cipher) {
		return cipher.decrypt(identifierEnc);
	}

}
