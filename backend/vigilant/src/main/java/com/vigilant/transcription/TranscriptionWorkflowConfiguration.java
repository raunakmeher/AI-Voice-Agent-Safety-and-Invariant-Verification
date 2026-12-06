package com.vigilant.transcription;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(RecordingProperties.class)
public class TranscriptionWorkflowConfiguration {
}
