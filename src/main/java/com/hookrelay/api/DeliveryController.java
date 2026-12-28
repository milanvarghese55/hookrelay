package com.hookrelay.api;

import com.hookrelay.api.dto.AttemptResponse;
import com.hookrelay.api.dto.DeliveryResponse;
import com.hookrelay.service.OpsService;
import com.hookrelay.service.ReplayService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/deliveries")
@Tag(name = "Deliveries")
public class DeliveryController {

    private final OpsService ops;
    private final ReplayService replayService;

    public DeliveryController(OpsService ops, ReplayService replayService) {
        this.ops = ops;
        this.replayService = replayService;
    }

    @GetMapping
    @Operation(summary = "List recent deliveries")
    public List<DeliveryResponse> recent() {
        return ops.recentDeliveries();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get a delivery job")
    public DeliveryResponse get(@PathVariable UUID id) {
        return ops.get(id);
    }

    @GetMapping("/{id}/attempts")
    @Operation(summary = "List delivery attempts")
    public List<AttemptResponse> attempts(@PathVariable UUID id) {
        return ops.attempts(id);
    }

    @PostMapping("/{id}/replay")
    @Operation(summary = "Replay a dead-lettered delivery")
    public DeliveryResponse replay(@PathVariable UUID id) {
        return replayService.replay(id);
    }
}
