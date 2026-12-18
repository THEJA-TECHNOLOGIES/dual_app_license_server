package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.Set;

import lombok.Builder;
import lombok.With;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import app.dual.dual_license_server.linkedaccount.LinkedAccount;

/**
 * One customer of a Business (an agency's client). It owns that customer's linked accounts, so
 * they stay when a member leaves. The name is unique (case-insensitive) among the Business's
 * non-archived workspaces. An archived workspace ({@code archivedAt} set) and its linked
 * accounts are hidden from members and can be restored within 30 days.
 */
@With
@Builder
@Document("workspaces")
public record Workspace(@Id String id, @Indexed(name = "businessId") String businessId, String name, String notes,
		String color, Set<LinkedAccount.Type> allowedTypes, String createdBy, Instant createdAt, Instant updatedAt,
		Instant archivedAt) {
}
