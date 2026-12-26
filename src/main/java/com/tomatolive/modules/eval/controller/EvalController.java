package com.tomatolive.modules.eval.controller;

import com.tomatolive.modules.eval.dto.EvalActorsRequest;
import com.tomatolive.modules.eval.dto.EvalActorsResponse;
import com.tomatolive.modules.eval.service.EvalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/eval")
@RequiredArgsConstructor
public class EvalController {

    private final EvalService evalService;

    @Value("${app.eval.enabled:false}")
    private boolean evalEnabled;

    @PostMapping("/actors")
    public ResponseEntity<?> createEvalActors(@Valid @RequestBody EvalActorsRequest request) {
        if (!evalEnabled) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body("Eval hook is disabled on this environment.");
        }
        EvalActorsResponse response = evalService.createActors(request);
        return ResponseEntity.ok(response);
    }
}
