package app.dual.dual_license_server.admin.dto.response;

import java.time.Instant;

import io.swagger.v3.oas.annotations.media.Schema;

import app.dual.dual_license_server.admin.Note;

@Schema(description = "An internal note by Theja staff.")
public record NoteResponse(String id, Note.TargetType targetType, String targetId, String staffId, String staffName, String text,
		Instant createdAt) {
}
