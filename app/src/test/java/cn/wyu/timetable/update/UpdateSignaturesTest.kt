package cn.wyu.timetable.update

import org.junit.Assert.*
import org.junit.Test

class UpdateSignaturesTest {
    @Test fun unchangedSignerWorksWithoutRotationHistory() {
        assertTrue(UpdateSignatures.accepts(setOf("current"), setOf("current"), null))
    }

    @Test fun verifiedForwardRotationAllowsOldAndIntermediateInstallations() {
        val history = listOf("original", "intermediate", "current")
        assertTrue(UpdateSignatures.accepts(setOf("original"), setOf("current"), history))
        assertTrue(UpdateSignatures.accepts(setOf("intermediate"), setOf("current"), history))
    }

    @Test fun unrelatedOrMissingProofCannotAuthorizeAnotherSigner() {
        assertFalse(UpdateSignatures.accepts(setOf("original"), setOf("current"), null))
        assertFalse(UpdateSignatures.accepts(setOf("stranger"), setOf("current"), listOf("original", "current")))
        assertFalse(UpdateSignatures.accepts(setOf("original"), setOf("stranger"), listOf("original", "current")))
    }

    @Test fun sharedAncestorDoesNotAuthorizeRollbackOrSiblingSigners() {
        assertFalse(UpdateSignatures.accepts(setOf("current"), setOf("original"), listOf("original")))
        assertFalse(UpdateSignatures.accepts(setOf("current"), setOf("sibling"), listOf("original", "sibling")))
    }

    @Test fun multipleSignersRequireAnExactSetMatch() {
        assertTrue(UpdateSignatures.accepts(setOf("a", "b"), setOf("b", "a"), null))
        assertFalse(UpdateSignatures.accepts(setOf("a", "b"), setOf("c"), listOf("a", "b", "c")))
        assertFalse(UpdateSignatures.accepts(setOf("a"), setOf("a", "b"), listOf("a", "b")))
    }

    @Test fun missingSignaturesAreRejected() {
        assertFalse(UpdateSignatures.accepts(emptySet(), emptySet<String>(), null))
        assertFalse(UpdateSignatures.accepts(setOf("current"), emptySet(), listOf("current")))
    }
}
