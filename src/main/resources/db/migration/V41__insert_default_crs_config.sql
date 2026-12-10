-- insert the default coordinate reference systems into the configuration table
INSERT INTO configuration ("key", version, json_value, available_for_viewer, created_by, created_date,
                           last_modified_by, last_modified_date)
VALUES ('selected-coordinate-reference-systems',
        0,
        '[
          {
            "code": "EPSG:3857",
            "name": "WGS 84 / Pseudo-Mercator",
            "type": "projected",
            "unit": "m",
            "bounds": {
              "maxx": 20037508,
              "maxy": 20048966,
              "minx": -20037508,
              "miny": -20048966
            },
            "areaOfUse": "World between 85.06°S and 85.06°N."
          },
          {
            "code": "EPSG:28992",
            "name": "Amersfoort / RD New",
            "type": "projected",
            "unit": "m",
            "bounds": {
              "maxx": 284300,
              "maxy": 636982,
              "minx": 635,
              "miny": 306595
            },
            "areaOfUse": "Netherlands - onshore, including Waddenzee, Dutch Wadden Islands and 12-mile offshore coastal zone."
          }
        ]',
        true,
        'backend-internal-admin',
        now(),
        'backend-internal-admin',
        now())
ON CONFLICT DO NOTHING;