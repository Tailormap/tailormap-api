-- Allow the OGC API - Features protocol in the feature source history table. The feature_source table itself has no
-- check constraint on the protocol. The constraint was created inline in V23, so it has the PostgreSQL default name.
alter table history.feature_source_revisions
    drop constraint feature_source_revisions_protocol_check;

alter table history.feature_source_revisions
    add constraint feature_source_revisions_protocol_check
        check (protocol in ('WFS', 'JDBC', 'OGC_API_FEATURES'));
