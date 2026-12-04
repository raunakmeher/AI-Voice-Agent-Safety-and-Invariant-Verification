ALTER TABLE call_events
    ADD CONSTRAINT uq_call_events_call_id_sequence_number
        UNIQUE (call_id, sequence_number);
