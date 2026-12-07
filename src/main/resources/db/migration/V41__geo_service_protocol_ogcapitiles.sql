-- Allow the OGC API - Tiles protocol in the geo service history table. The geo_service table itself has no check
-- constraint on the protocol. The constraint was created inline in V23, so it has the PostgreSQL default name.
alter table history.geo_service_revisions
    drop constraint geo_service_revisions_protocol_check;

alter table history.geo_service_revisions
    add constraint geo_service_revisions_protocol_check
        check (protocol in ('WMS', 'WMTS', 'XYZ', 'TILES3D', 'QUANTIZEDMESH', 'OGCAPITILES', 'LEGEND'));
