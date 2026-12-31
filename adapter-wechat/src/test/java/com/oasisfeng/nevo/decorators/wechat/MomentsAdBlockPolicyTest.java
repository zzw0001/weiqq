package com.oasisfeng.nevo.decorators.wechat;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Locks the Moments ad-block version gate: 8.0.81/3240 gets the new anchors, unknown builds fail closed. */
public class MomentsAdBlockPolicyTest {
	@Test public void verifiedWeChat8081GetsLegacyNativeAndNewAnchors() {
		MomentsAdBlockPolicy.Plan plan = MomentsAdBlockPolicy.forVersion("8.0.81", 3240);
		assertTrue(plan.allowed);
		assertTrue(plan.legacyAnchors);
		assertTrue(plan.nativeBindFilter);
		assertTrue(plan.newAnchors);
	}

	@Test public void verifiedWeChat8080GetsLegacyAndNativeButNotNewAnchors() {
		for (long code : new long[]{3200, 3202, 3220}) {
			MomentsAdBlockPolicy.Plan plan = MomentsAdBlockPolicy.forVersion("8.0.80", code);
			assertTrue(plan.allowed);
			assertTrue(plan.legacyAnchors);
			assertTrue(plan.nativeBindFilter);
			assertFalse(plan.newAnchors);
		}
	}

	@Test public void olderBuildsFallBackToLegacyOnly() {
		MomentsAdBlockPolicy.Plan plan = MomentsAdBlockPolicy.forVersion("8.0.79", 3183);
		assertTrue(plan.allowed);
		assertTrue(plan.legacyAnchors);
		assertFalse(plan.nativeBindFilter);
		assertFalse(plan.newAnchors);
	}

	@Test public void unverifiedOrNewerBuildsFailClosed() {
		assertFalse(MomentsAdBlockPolicy.forVersion("8.0.82", 3250).allowed);
		assertFalse(MomentsAdBlockPolicy.forVersion("8.0.81", 9999).allowed);
		assertFalse(MomentsAdBlockPolicy.forVersion(null, 3240).allowed);
		assertFalse(MomentsAdBlockPolicy.forVersion("8.0.81", 0).allowed);
	}
}
