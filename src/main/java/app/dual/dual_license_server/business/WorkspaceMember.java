package app.dual.dual_license_server.business;

import java.time.Instant;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

/** A member's role in one workspace (at most one per workspace). */
@With
@Builder
@Document("workspace_members")
@CompoundIndex(name = "workspaceId_userId_unique", def = "{ 'workspaceId': 1, 'userId': 1 }", unique = true)
public record WorkspaceMember(@Id String id, String workspaceId, String businessId, @Indexed(name = "userId") String userId,
		WorkspaceRole role, String addedBy, Instant addedAt) {
}
