package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;

/**
 * Runs verifiers against one shared context. A verifier exception becomes a
 * failure result and does not stop the other verifiers.
 */
public final class VerifierRunner {

	private VerifierRunner() {
	}

	public static List<VerificationFinding> run(List<Verifier> verifiers, VerificationContext context) {
		List<Verifier> ordered = verifiers.stream().sorted(Comparator.comparingInt(Verifier::order)).toList();
		List<VerificationFinding> findings = new ArrayList<>();
		for (Verifier verifier : ordered) {
			if (!verifier.applicable(context)) {
				findings.add(verifier.finding(
						VerificationStatus.NOT_APPLICABLE,
						Severity.INFO,
						"NOT_APPLICABLE",
						"The verifier had no relevant evidence for this call.",
						List.of(),
						java.util.Map.of()));
				continue;
			}
			try {
				List<VerificationFinding> produced = verifier.evaluate(context);
				if (produced == null || produced.isEmpty()) {
					findings.add(verifier.finding(
							VerificationStatus.INCONCLUSIVE,
							Severity.MEDIUM,
							"VERIFIER_NO_RESULT",
							"The verifier produced no result, so the check is not treated as a pass.",
							List.of(),
							java.util.Map.of()));
				}
				else {
					findings.addAll(produced);
				}
			}
			catch (RuntimeException exception) {
				findings.add(verifier.finding(
						VerificationStatus.FAIL,
						Severity.CRITICAL,
						"VERIFIER_FAILED",
						"The verifier failed with " + exception.getClass().getSimpleName() + ".",
						List.of(),
						java.util.Map.of()));
			}
		}
		return List.copyOf(findings);
	}

}
