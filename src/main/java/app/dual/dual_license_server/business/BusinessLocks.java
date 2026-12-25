package app.dual.dual_license_server.business;

import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.billing.PlanCatalog;
import app.dual.dual_license_server.common.PlanProperties;
import app.dual.dual_license_server.common.PlanProperties.Plan;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.linkedaccount.LinkedAccount;
import app.dual.dual_license_server.linkedaccount.LinkedAccountRepository;

/**
 * What is over a Business's plan limits (after a downgrade): the oldest workspaces, and the oldest
 * linked accounts of each, stay usable and the newer ones are locked. Computed on every read and
 * never stored, so an upgrade, a delete or an archive unlocks the next ones by itself. Locked
 * items can be viewed, deleted and archived, but not added to or edited.
 */
@Component
@RequiredArgsConstructor
public class BusinessLocks {

	private final PlanCatalog plans;

	private final WorkspaceRepository workspaces;

	private final LinkedAccountRepository linkedAccounts;

	/** Ids of the locked non-archived workspaces and of the locked live linked accounts in non-archived workspaces. */
	public record Locks(Set<String> workspaceIds, Set<String> linkedAccountIds) {

		public static final Locks NONE = new Locks(Set.of(), Set.of());

	}

	/** The locks under the plan that applies now ({@link BusinessService#effectivePlanCode}). */
	public Mono<Locks> locks(Business b) {
		// The same limits as BusinessService.limits, which can't be used here (it depends on this class).
		Plan plan = this.plans.limits(BusinessService.effectivePlanCode(b));
		int maxWorkspaces = plan.maxWorkspaces();
		int maxAccounts = plan.maxLinkedAccountsPerWorkspace();
		if (maxWorkspaces == PlanProperties.UNLIMITED && maxAccounts == PlanProperties.UNLIMITED) {
			return Mono.just(Locks.NONE);
		}
		return this.workspaces.findByBusinessIdOrderByCreatedAtAsc(b.id())
			.filter(w -> w.archivedAt() == null)
			.sort(Comparator.comparing(Workspace::createdAt, Comparator.<Instant>naturalOrder()).thenComparing(Workspace::id))
			.map(Workspace::id)
			.collectList()
			.flatMap(ids -> {
				Set<String> locked = (maxWorkspaces == PlanProperties.UNLIMITED) ? Set.of()
						: ids.stream().skip(maxWorkspaces).collect(Collectors.toSet());
				return this.linkedAccounts.findByWorkspaceIdInAndDeletedAtIsNull(ids, Sort.by("createdAt", "id"))
					.collectList()
					.map(accounts -> new Locks(locked, lockedAccounts(accounts, locked, maxAccounts)));
			});
	}

	/** 409 {@code /problems/plan-limit-locked} when any of these workspaces is locked. */
	public Mono<Void> requireUnlocked(Business b, Collection<String> workspaceIds) {
		return workspaceIds.isEmpty() ? Mono.empty()
				: locks(b).flatMap(locks -> workspaceIds.stream().anyMatch(locks.workspaceIds()::contains)
						? Mono.error(new ApiException(ErrorCode.PLAN_LIMIT_LOCKED)) : Mono.empty());
	}

	/** {@code accounts} are oldest first. */
	private static Set<String> lockedAccounts(List<LinkedAccount> accounts, Set<String> lockedWorkspaces, int max) {
		Map<String, Integer> seen = new HashMap<>();
		Set<String> locked = new HashSet<>();
		for (LinkedAccount account : accounts) {
			int position = seen.merge(account.workspaceId(), 1, Integer::sum);
			if (lockedWorkspaces.contains(account.workspaceId()) || (max != PlanProperties.UNLIMITED && position > max)) {
				locked.add(account.id());
			}
		}
		return locked;
	}

}
