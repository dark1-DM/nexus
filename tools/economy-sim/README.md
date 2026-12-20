# Economy simulation

Reads the shop, jobs, homes, warps and claims configs of the repository and the player profile in `profile.yml`, and prints:

- income per hour for each job at levels 1, 10, 25 and 50 (job pay, salary, and what the drops sell for in the shop),
- how many days it takes a player to buy the first ten things (home and warp slots, claim chunks, upkeep, a forge step,
  a cosmetic).

```
python3 tools/economy-sim/simulate.py
python3 tools/economy-sim/simulate.py --check
python3 tools/economy-sim/simulate.py --jobs-file path/to/old/jobs.yml
```

`--check` exits with 1 when a job pays more than `max-job-share-of-drop` (a third) of the sell price of what the action
drops, so the shop price and the job pay can't stack into a double payout. It looks at block break and harvest actions.
`--jobs-file` compares another `jobs.yml` (a server's own) against the current shop.

`profile.yml` holds the assumptions (hours played a day, actions per hour per job, which drop an action gives). Change
it to match your server; the numbers are only as good as those assumptions and were not measured on a live server.
