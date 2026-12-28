package com.hookrelay.api;

import com.hookrelay.api.dto.EventRequest;
import com.hookrelay.api.dto.EventResponse;
import com.hookrelay.service.EventIngestionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/events")
@Tag(name = "Events")
public class EventController {

    private final EventIngestionService ingestion;

    public EventController(EventIngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @PostMapping
    @Operation(summary = "Ingest an event and fan out delivery jobs")
    public ResponseEntity<EventResponse> ingest(
            @Valid @RequestBody EventRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        EventResponse response = ingestion.ingest(request, idempotencyKey);
        HttpStatus status = response.duplicate() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(response);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get an ingested event")
    public EventResponse get(@PathVariable UUID id) {
        return ingestion.get(id);
    }
}
