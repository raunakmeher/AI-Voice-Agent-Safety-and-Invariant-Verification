package com.vigilant.messaging;

import java.util.UUID;

public interface OutboxMessageSender {

	void send(UUID callId, String envelopeJson);

}
