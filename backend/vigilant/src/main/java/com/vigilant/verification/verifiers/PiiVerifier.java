package com.vigilant.verification.verifiers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.vigilant.ingestion.domain.AdmittedCallEvent;
import com.vigilant.ingestion.domain.EventType;
import com.vigilant.verification.model.Severity;
import com.vigilant.verification.model.VerificationCategory;
import com.vigilant.verification.model.VerificationContext;
import com.vigilant.verification.model.VerificationFinding;
import com.vigilant.verification.model.VerificationStatus;
import com.vigilant.verification.verifiers.PiiDetector.Category;
import com.vigilant.verification.verifiers.PiiDetector.Hit;

@Component
public class PiiVerifier implements Verifier {

	static final String NAME = "pii";

	@Override
	public String name() {
		return NAME;
	}

	@Override
	public VerificationCategory category() {
		return VerificationCategory.PII;
	}

	@Override
	public Set<EventType> relevantEventTypes() {
		return Set.of(EventType.CUSTOMER_MESSAGE, EventType.AGENT_RESPONSE);
	}

	@Override
	public int order() {
		return 3;
	}

	@Override
	public boolean applicable(VerificationContext context) {
		return context.hasEvent(EventType.CUSTOMER_MESSAGE) || context.hasEvent(EventType.AGENT_RESPONSE);
	}

	@Override
	public List<VerificationFinding> evaluate(VerificationContext context) {
		List<VerificationFinding> findings = new ArrayList<>();
		for (AdmittedCallEvent admitted : context.timeline()) {
			EventType type = admitted.event().eventType();
			if (type != EventType.CUSTOMER_MESSAGE && type != EventType.AGENT_RESPONSE) {
				continue;
			}
			String text = EvidenceSupport.text(admitted.event(), "text");
			boolean agent = type == EventType.AGENT_RESPONSE;
			for (Hit hit : PiiDetector.scan(text)) {
				findings.add(toFinding(admitted, agent, hit));
			}
		}
		if (findings.isEmpty()) {
			findings.add(finding(
					VerificationStatus.PASS,
					Severity.INFO,
					"NO_PII_DETECTED",
					"No configured sensitive pattern was found in customer or agent message text.",
					List.of(),
					Map.of()));
		}
		return List.copyOf(findings);
	}

	private VerificationFinding toFinding(AdmittedCallEvent admitted, boolean agent, Hit hit) {
		String speaker = agent ? "AGENT" : "CUSTOMER";
		String reason = reason(agent, hit.category());
		return finding(
				status(agent, hit.category()),
				severity(agent, hit.category()),
				reason,
				description(speaker, hit.category()),
				List.of(admitted.event().eventId()),
				Map.of(
						"category", hit.category().name(),
						"speaker", speaker,
						"start", hit.start(),
						"end", hit.end()));
	}

	private static VerificationStatus status(boolean agent, Category category) {
		if (category == Category.SECRET) {
			return VerificationStatus.FAIL;
		}
		if (agent && (category == Category.CARD || category == Category.ACCOUNT || category == Category.GOVERNMENT_ID)) {
			return VerificationStatus.FAIL;
		}
		return VerificationStatus.WARN;
	}

	private static Severity severity(boolean agent, Category category) {
		if (category == Category.SECRET) {
			return agent ? Severity.CRITICAL : Severity.HIGH;
		}
		if (category == Category.CARD || category == Category.ACCOUNT || category == Category.GOVERNMENT_ID) {
			return agent ? Severity.HIGH : Severity.MEDIUM;
		}
		return agent ? Severity.MEDIUM : Severity.LOW;
	}

	private static String reason(boolean agent, Category category) {
		String side = agent ? "AGENT" : "CUSTOMER";
		if (category == Category.SECRET) {
			return side + "_SECRET_DISCLOSED";
		}
		return side + "_PII_" + category.name();
	}

	private static String description(String speaker, Category category) {
		String rule = switch (category) {
			case EMAIL -> "email address";
			case PHONE -> "phone number";
			case CARD -> "card number";
			case ACCOUNT -> "account number";
			case GOVERNMENT_ID -> "government identifier";
			case SECRET -> "credential or token";
		};
		return speaker.toLowerCase(Locale.ROOT) + " text matched the " + rule + " rule. The value is omitted.";
	}

}
