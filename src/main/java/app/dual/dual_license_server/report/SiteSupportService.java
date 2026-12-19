package app.dual.dual_license_server.report;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import app.dual.dual_license_server.common.Hashes;
import app.dual.dual_license_server.report.dto.response.SiteSupportListResponse;
import app.dual.dual_license_server.report.dto.response.SiteSupportResponse;
import app.dual.dual_license_server.report.mapper.SiteSupportMapper;

/** {@code GET /v1/site-support}: every entry, with a weak ETag so unchanged lists answer 304. */
@Service
@RequiredArgsConstructor
public class SiteSupportService {

	private final ReactiveMongoTemplate mongo;

	private final SiteSupportMapper mapper;

	public Mono<ResponseEntity<SiteSupportListResponse>> list(String ifNoneMatch) {
		return this.mongo.find(new Query().with(Sort.by("_id")), SiteSupport.class)
			.map(this.mapper::toResponse)
			.collectList()
			.map(items -> {
				String etag = etag(items);
				if (etag.equals(ifNoneMatch)) {
					return ResponseEntity.status(304).eTag(etag).<SiteSupportListResponse>build();
				}
				return ResponseEntity.ok().eTag(etag).body(new SiteSupportListResponse(items));
			});
	}

	/** Changes whenever an entry is added or updated (ids and update times). */
	static String etag(List<SiteSupportResponse> items) {
		StringBuilder all = new StringBuilder();
		for (SiteSupportResponse item : items) {
			all.append(item.id()).append('@').append(item.updatedAt()).append(';');
		}
		return "W/\"" + Hashes.sha256(all.toString()).substring(0, 20) + "\"";
	}

}
