package app.dual.dual_license_server.admin;

import java.time.Clock;
import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.admin.dto.response.NoteResponse;
import app.dual.dual_license_server.admin.mapper.AdminMapper;
import app.dual.dual_license_server.business.BusinessRepository;
import app.dual.dual_license_server.common.Ids;
import app.dual.dual_license_server.common.exception.ApiException;
import app.dual.dual_license_server.common.exception.ErrorCode;
import app.dual.dual_license_server.user.UserRepository;

/** Internal notes on users and Businesses: every role reads; OWNER, SUPPORT and FINANCE write. Not audited. */
@Service
@RequiredArgsConstructor
public class NoteService {

	static final int MAX_NOTES = 200;

	private final StaffAccess access;

	private final UserRepository users;

	private final BusinessRepository businesses;

	private final AdminMapper mapper;

	private final ReactiveMongoTemplate mongo;

	private final Clock clock;

	/** Newest first, the latest 200; 404 when the user or Business doesn't exist. */
	public Mono<List<NoteResponse>> list(StaffPrincipal principal, Note.TargetType type, String targetId) {
		Query query = Query.query(Criteria.where("targetType").is(type).and("targetId").is(targetId))
			.with(Sort.by(Sort.Direction.DESC, "createdAt"))
			.limit(MAX_NOTES);
		return this.access.caller(principal, StaffRole.values())
			.then(target(type, targetId))
			.then(this.mongo.find(query, Note.class).map(this.mapper::toNote).collectList());
	}

	public Mono<NoteResponse> create(StaffPrincipal principal, Note.TargetType type, String targetId, String text) {
		return this.access.caller(principal, StaffRole.OWNER, StaffRole.SUPPORT, StaffRole.FINANCE)
			.flatMap(caller -> target(type, targetId).then(this.mongo.insert(Note.builder()
				.id(Ids.newId())
				.targetType(type)
				.targetId(targetId)
				.staffId(caller.id())
				.staffName(caller.name())
				.text(text.trim())
				.createdAt(this.clock.instant())
				.build())))
			.map(this.mapper::toNote);
	}

	private Mono<Void> target(Note.TargetType type, String targetId) {
		return switch (type) {
			case USER -> this.users.existsById(targetId)
				.flatMap(found -> found ? Mono.<Void>empty() : Mono.error(new ApiException(ErrorCode.USER_NOT_FOUND)));
			case BUSINESS -> this.businesses.existsById(targetId)
				.flatMap(found -> found ? Mono.<Void>empty() : Mono.error(new ApiException(ErrorCode.BUSINESS_NOT_FOUND)));
		};
	}

}
