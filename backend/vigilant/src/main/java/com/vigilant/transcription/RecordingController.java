package com.vigilant.transcription;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/v1/recordings")
public class RecordingController {

	private final RecordingUploadService uploads;
	private final TranscriptionService transcriptions;
	private final TranscriptCommitService commits;

	public RecordingController(RecordingUploadService uploads, TranscriptionService transcriptions,
			TranscriptCommitService commits) {
		this.uploads = uploads;
		this.transcriptions = transcriptions;
		this.commits = commits;
	}

	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<RecordingUploadResponse> upload(
			@RequestParam("file") MultipartFile file,
			@RequestParam("customerReference") String customerReference,
			@RequestParam(value = "callId", required = false) UUID callId) {
		TranscriptionJobCreateResult result = uploads.upload(file, customerReference, callId);
		TranscriptionJob job = result.job();
		RecordingUploadResponse response = new RecordingUploadResponse(job.jobId(), job.callId(), job.mediaId(), job.status());
		return ResponseEntity.status(result.created() ? HttpStatus.ACCEPTED : HttpStatus.OK).body(response);
	}

	@GetMapping("/{jobId}")
	public RecordingDetailsResponse get(@PathVariable UUID jobId) {
		TranscriptionJob job = transcriptions.findById(jobId)
				.orElseThrow(() -> new RecordingException(RecordingErrorCode.RECORDING_NOT_FOUND));
		return RecordingDetailsResponse.from(job, transcriptions.findSegments(jobId));
	}

	@PutMapping("/{jobId}/speakers")
	public RecordingDetailsResponse assignSpeakers(
			@PathVariable UUID jobId,
			@RequestBody @NotNull List<@Valid SpeakerAssignmentRequest> request) {
		Map<UUID, TranscriptSpeaker> assignments = new HashMap<>();
		if (request == null) throw new RecordingException(RecordingErrorCode.INVALID_SPEAKER_ASSIGNMENT);
		for (SpeakerAssignmentRequest assignment : request) {
			if (assignment == null || assignment.segmentId() == null || assignment.speaker() == null) {
				throw new RecordingException(RecordingErrorCode.INVALID_SPEAKER_ASSIGNMENT);
			}
			if (assignments.putIfAbsent(assignment.segmentId(), assignment.speaker()) != null) {
				throw new RecordingException(RecordingErrorCode.INVALID_SPEAKER_ASSIGNMENT);
			}
		}
		transcriptions.assignSpeakers(jobId, assignments);
		return get(jobId);
	}

	@PostMapping("/{jobId}/commit")
	public CommitResponse commit(@PathVariable UUID jobId) {
		return commits.commit(jobId);
	}
}
