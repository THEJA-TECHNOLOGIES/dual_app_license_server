package app.dual.dual_license_server.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class IdsTest {

	@Test
	void idsSortByCreationTime() throws InterruptedException {
		List<String> ids = new ArrayList<>();
		for (int i = 0; i < 10_000; i++) {
			ids.add(Ids.newId());
			if (i % 2_500 == 0) {
				Thread.sleep(2); // cross millisecond boundaries too (test code only)
			}
		}
		assertThat(ids).isSorted();
		assertThat(new HashSet<>(ids)).hasSameSizeAs(ids);
	}

	@Test
	void idsAreVersion7WithRfcVariantAndCurrentTimestamp() {
		long before = System.currentTimeMillis();
		UUID id = UUID.fromString(Ids.newId());
		long after = System.currentTimeMillis();

		assertThat(id.version()).isEqualTo(7);
		assertThat(id.variant()).isEqualTo(2);
		long millis = id.getMostSignificantBits() >>> 16;
		// The counter may push the timestamp a little ahead under heavy use.
		assertThat(millis).isBetween(before, after + 50);
	}

}
