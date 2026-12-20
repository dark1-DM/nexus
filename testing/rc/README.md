# Release candidate live runs (2.0.0)

Scripts and results of the live runs against the merged tree. They expect a throwaway Paper 26.3 server in
`/root/testserver` (jar named `paper.jar`), MariaDB with a database `nexus` and user `nexus`, the plugin JARs built from
this tree, and Node with `mineflayer` (see `testing/ingame/package.json`). `NEXUS_TEST_STATE` points at a folder for pid files.

- `s11-prep.sh`, `s11-fresh.sh`: fresh database, all JARs, MariaDB storage, quiet game rules, a stone platform at spawn.
  `s11-net.py` writes the NexusNetwork server id and the shared secret (32 characters or more, read from `net.secret`).
- `chain1.sh`: Stage 10 suites (`s10-*.js`) and the NexusHub suite (`hub.js`). `chain2.sh`: Hub again, the 40-player load run and the two-server run.
- `s15.js` and `s15-cfg.sh`: Scoreboard, Holograms, NPC, Portals and Leaderboards (`main`), then the same server restarted (`after`).
  The config script turns off NexusCombat's newbie protection, which otherwise blocks all player damage for 30 minutes.

Results are in `testing/ingame/results-rc-*.json` and `results-multi-rc.json`; console output of the runs in `testing/rc-logs/`.
