-- Registry of event publications (M06-T02, ADR 0038): Spring Modulith stores here, in the transaction that publishes
-- an event, one row per transactional listener that must receive it, and deletes it once the listener finishes
-- (spring.modulith.events.completion-mode: delete). What stays is what failed, to be tried again.
--
-- The columns and the hash index are the ones of Spring Modulith 2.2 for PostgreSQL (schema version 2): its library
-- reads and writes the table, so it has no tenant_id and no Row Level Security. It is the one table of `public`
-- without them besides Flyway's, and RowLevelSecurityGuardTests treats it as an explicit exception: these columns and
-- exactly these grants. In return, an event only carries identifiers, never personal or clinical data
-- (EventPublicationRegistryTests), and no endpoint reads the table.
--
-- To undo it by hand: DROP TABLE event_publication;

CREATE TABLE event_publication
(
    id                     uuid        PRIMARY KEY,
    listener_id            text        NOT NULL,
    event_type             text        NOT NULL,
    serialized_event       text        NOT NULL,
    publication_date       timestamptz NOT NULL,
    completion_date        timestamptz,
    status                 text,
    completion_attempts    int,
    last_resubmission_date timestamptz
);

CREATE INDEX event_publication_serialized_event_hash_idx ON event_publication USING hash (serialized_event);
CREATE INDEX event_publication_by_completion_date_idx ON event_publication (completion_date);

-- V001 already gives SELECT, INSERT and UPDATE. DELETE, because a finished publication is removed: it is not clinical
-- data, only the trace of a notice already given.
REVOKE ALL ON TABLE event_publication FROM PUBLIC;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE event_publication TO dentasoft_app;
