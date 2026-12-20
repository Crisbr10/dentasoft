package app.dentasoft.scheduling.web;

import app.dentasoft.scheduling.AgendaBlock;
import app.dentasoft.scheduling.AgendaBlockResult;
import app.dentasoft.scheduling.internal.AgendaBlocks;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Blocks of a practitioner, a room or the whole clinic (M06-T03, ADR 0040). A block cancels no appointment: creating or
 * changing one answers with the appointments it overlaps, identifiers and times only, for reception to decide. Nor does
 * it stop new appointments from being given. Authorization lives in {@link AgendaBlocks}.
 */
@RestController
@RequestMapping(AgendaBlocksController.PATH)
class AgendaBlocksController {

    static final String PATH = "/api/v1/clinic/agenda-blocks";

    private final AgendaBlocks blocks;

    AgendaBlocksController(AgendaBlocks blocks) {
        this.blocks = blocks;
    }

    /**
     * The blocks that overlap a period of at most 366 days, by start.
     *
     * @param from the start of the period (ISO 8601)
     * @param to the end of the period, not included (ISO 8601)
     */
    @GetMapping
    List<AgendaBlock> listAgendaBlocks(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return blocks.list(from, to);
    }

    @PostMapping
    ResponseEntity<AgendaBlockResult> createAgendaBlock(
            @Valid @RequestBody AgendaBlockRequest body, HttpServletRequest request) {
        AgendaBlockResult result = blocks.create(body.toBlock());
        // Relative, with the context path: never built from the request's Host header.
        URI uri = URI.create(
                request.getContextPath() + PATH + "/" + result.block().id());
        return ResponseEntity.created(uri).body(result);
    }

    @PutMapping("/{id}")
    AgendaBlockResult changeAgendaBlock(@PathVariable UUID id, @Valid @RequestBody AgendaBlockChangeRequest body) {
        return blocks.change(id, body.reason(), body.startsAt(), body.endsAt(), body.version());
    }

    /** Gives the block's time back to the agenda. */
    @PostMapping("/{id}/removal")
    ResponseEntity<Void> removeAgendaBlock(@PathVariable UUID id, @Valid @RequestBody RemovalRequest body) {
        blocks.remove(id, body.version());
        return ResponseEntity.noContent().build();
    }
}
