package app.dual.dual_license_server.linkedaccount.mapper;

import org.mapstruct.BeanMapping;
import org.mapstruct.Context;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.Named;

import app.dual.dual_license_server.common.security.DataCipher;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.dto.response.LinkedAccountResponse;

@Mapper
public interface LinkedAccountMapper {

	/** A live item with its identifier decrypted, or a tombstone ({@code id, version, deletedAt}). */
	default LinkedAccountResponse toResponse(LinkedAccount account, @Context DataCipher cipher) {
		return (account.deletedAt() != null) ? toTombstone(account) : toLive(account, cipher);
	}

	@Mapping(target = "identifier", source = "identifierEnc", qualifiedByName = "decrypt")
	LinkedAccountResponse toLive(LinkedAccount account, @Context DataCipher cipher);

	@BeanMapping(ignoreByDefault = true)
	@Mapping(target = "id", source = "id")
	@Mapping(target = "version", source = "version")
	@Mapping(target = "deletedAt", source = "deletedAt")
	LinkedAccountResponse toTombstone(LinkedAccount account);

	@Named("decrypt")
	default String decrypt(String identifierEnc, @Context DataCipher cipher) {
		return cipher.decrypt(identifierEnc);
	}

}
