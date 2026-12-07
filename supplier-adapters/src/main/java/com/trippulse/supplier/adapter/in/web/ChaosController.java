package com.trippulse.supplier.adapter.in.web;

import com.trippulse.supplier.adapter.in.web.SupplierApi.ChaosRequest;
import com.trippulse.supplier.adapter.in.web.SupplierApi.ChaosView;
import com.trippulse.supplier.application.port.in.ChaosOperations;
import com.trippulse.supplier.domain.SupplierType;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Fault injection for demos and resilience tests. Unsecured until phase 6, where it becomes
 * admin-only (and is disabled outright in production profiles).
 */
@RestController
@RequestMapping("/api/v1/chaos")
class ChaosController {

    private final ChaosOperations chaos;

    ChaosController(ChaosOperations chaos) {
        this.chaos = chaos;
    }

    @GetMapping
    Map<String, ChaosView> current() {
        Map<String, ChaosView> view = new LinkedHashMap<>();
        chaos.current().forEach((type, settings) -> view.put(type.key(), ChaosView.of(settings)));
        return view;
    }

    @PutMapping("/{type}")
    ChaosView set(@PathVariable String type, @Valid @RequestBody ChaosRequest body) {
        return ChaosView.of(chaos.set(SupplierType.fromPath(type), body.toSettings()));
    }

    @DeleteMapping
    ResponseEntity<Void> reset() {
        chaos.reset();
        return ResponseEntity.noContent().build();
    }
}
