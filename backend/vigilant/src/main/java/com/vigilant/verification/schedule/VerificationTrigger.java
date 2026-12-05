package com.vigilant.verification.schedule;

import java.util.UUID;

public interface VerificationTrigger {

	void onCallProgress(UUID callId);

}
