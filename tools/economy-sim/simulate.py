#!/usr/bin/env python3
"""Economy simulation for the Nexus plugins.

Reads the real config files of NexusJobs, NexusShop, NexusRewards, NexusQuests, NexusHomes, NexusWarps, NexusClaims,
NexusForge and NexusCosmetics, plays one hour at a time with the behaviour in profile.yml, and prints

  * the income per hour of every job at several levels,
  * the first ten purchases and the day each one becomes affordable,
  * (with --check) every job action that pays more than max-job-share-of-drop of its drop's shop price.

    python3 tools/economy-sim/simulate.py                 # report
    python3 tools/economy-sim/simulate.py --check         # exit 1 when a job pays twice for the same item
    python3 tools/economy-sim/simulate.py --jobs-file old-jobs.yml --check   # compare an older jobs.yml

The numbers are only as good as profile.yml: it states how many ores, crops and mobs a player handles per hour.
"""
import argparse
import fnmatch
import math
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parents[2]


def load(path):
    with open(path, encoding="utf-8") as f:
        return yaml.safe_load(f) or {}


def formula(text, **variables):
    """Evaluates a config formula such as '100 + 20 * (level - 1) ^ 1.4'."""
    if str(text).strip().lower() == "none":
        return None
    env = {"min": min, "max": max, "floor": math.floor, "ceil": math.ceil, "round": round, "sqrt": math.sqrt,
           "abs": abs, "log": math.log, "pow": math.pow}
    env.update(variables)
    return float(eval(str(text).replace("^", "**"), {"__builtins__": {}}, env))


class World:
    def __init__(self, jobs_file=None):
        r = ROOT
        self.profile = load(Path(__file__).with_name("profile.yml"))
        self.jobs_cfg = load(r / "NexusJobs/src/main/resources/config.yml")
        self.jobs = load(jobs_file or r / "NexusJobs/src/main/resources/jobs.yml")["jobs"]
        self.shop_cfg = load(r / "NexusShop/src/main/resources/config.yml")
        shop = load(r / "NexusShop/src/main/resources/shop.yml")["categories"]
        self.rewards = load(r / "NexusRewards/src/main/resources/rewards.yml")
        self.quests = load(r / "NexusQuests/src/main/resources/quests.yml")["quests"]
        self.homes = load(r / "NexusHomes/src/main/resources/config.yml")
        self.warps = load(r / "NexusWarps/src/main/resources/config.yml")
        self.claims = load(r / "NexusClaims/src/main/resources/config.yml")
        self.forge = load(r / "NexusForge/src/main/resources/config.yml")
        self.cosmetics = load(r / "NexusCosmetics/src/main/resources/cosmetics.yml")
        self.items = {}
        for cat in shop.values():
            for item in cat["items"].values():
                material = item.get("material") or (item.get("item") or {}).get("material")
                self.items[material] = item

    def sell_per_item(self, material):
        item = self.items.get(material)
        if not item or item.get("sell", -1) is None or item.get("sell", -1) < 0:
            return 0.0
        return item["sell"] / item.get("amount", 1)

    def units(self, material):
        return self.items[material].get("amount", 1)

    def multiplier(self, units_per_hour):
        """Steady-state price multiplier when the player sells this many units an hour (dynamic pricing)."""
        d = self.shop_cfg.get("dynamic-pricing", {})
        if not d.get("enabled"):
            return 1.0
        decay = -math.log(1 - d.get("recovery-per-hour", 0.05))
        demand = units_per_hour / decay
        return max(d.get("min-multiplier", 0.5), min(d.get("max-multiplier", 2.0), 1 - d.get("step", 0.002) * demand))

    # ---------------------------------------------------------------- job actions

    def actions_for(self, job, target):
        """Actions of a job that pay for a target (a block or mob name)."""
        out = []
        for a in self.jobs[job]["actions"]:
            targets = a.get("targets")
            if targets is None:
                # An action without targets pays for anything of its type; the profile names such work by its type (BREED).
                if target == a["type"]:
                    out.append(a)
            elif any(fnmatch.fnmatchcase(target, str(t)) for t in targets):
                out.append(a)
        return out

    def drop_value(self, target):
        """Shop value of what the target drops (items per target times the shop's sell price)."""
        return sum(n * self.sell_per_item(m) for m, n in self.profile["drops"].get(target, {}).items())

    def check(self):
        limit = self.profile["max-job-share-of-drop"]
        bad = []
        for job, data in self.jobs.items():
            for a in data["actions"]:
                if a.get("type") not in ("BLOCK_BREAK", "HARVEST"):
                    continue  # kills, crafting and placing don't hand the player the item the action pays for
                for target in a.get("targets", []) or []:
                    value = self.drop_value(str(target))
                    if value > 0 and a.get("money", 0) > limit * value:
                        bad.append((job, str(target), a["money"], value))
        return bad

    # ---------------------------------------------------------------- income

    def job_hour(self, job, level):
        """(money from actions, xp, shop income) for one hour of play at a job level."""
        rates = self.profile["jobs"].get(job, {})
        pay = self.jobs_cfg["payments"]
        bonus = 1 + self.jobs[job].get("income-bonus-per-level", 0) * (level - 1) / 100.0
        xp_bonus = 1 + self.jobs[job].get("xp-bonus-per-level", 0) * (level - 1) / 100.0
        money = xp = 0.0
        for target, rate in rates.items():
            for a in self.actions_for(job, target):
                money += rate * a.get("money", 0) * bonus * pay.get("money-multiplier", 1.0)
                xp += rate * a.get("xp", 0) * xp_bonus * pay.get("xp-multiplier", 1.0)
        shop = self.shop_hour(rates)
        return money, xp, shop

    def shop_hour(self, rates):
        """Money per hour from selling everything the work drops, with dynamic prices and daily sell caps."""
        per_day = self.profile["player"]["hours-per-day"]
        counts = {}
        for target, rate in rates.items():
            for material, n in self.profile["drops"].get(target, {}).items():
                counts[material] = counts.get(material, 0) + rate * n
        total = 0.0
        for material, count in counts.items():
            price = self.sell_per_item(material)
            if price <= 0:
                continue
            amount = self.units(material)
            cap = (self.items[material].get("stock") or {}).get("per-player-sell")
            units_per_hour = count / amount
            if cap is not None and units_per_hour * per_day > cap:
                units_per_hour = cap / per_day
            total += units_per_hour * amount * price * self.multiplier(units_per_hour)
        return total

    def salary_hour(self, job, level):
        salary = self.jobs[job].get("salary", self.jobs_cfg["salary"]["formula"])
        cfg = self.jobs_cfg["salary"]
        value = formula(salary, level=level) if cfg.get("enabled") else None
        return 0.0 if value is None else value * 60.0 / cfg["interval-minutes"]

    def xp_needed(self, job, level):
        text = self.jobs[job].get("xp-formula", self.jobs_cfg["levels"]["xp-formula"])
        return formula(text, level=level)

    def extras_per_day(self):
        """Money a day from the daily reward, quests and playtime rewards."""
        p = self.profile["player"]
        days = self.rewards["daily"]["days"]
        money = sum((d.get("rewards") or {}).get("money", 0) for d in days.values()) / len(days)
        bonus = self.rewards["daily"].get("streak-bonus", {})
        money *= 1 + bonus.get("max-percent", 0) / 200.0
        total = money if p["does-daily-reward"] else 0.0
        daily = [(q.get("rewards") or {}).get("money", 0) for q in self.quests.values() if (q.get("type") or q.get("category")) == "daily"]
        weekly = [(q.get("rewards") or {}).get("money", 0) for q in self.quests.values() if (q.get("type") or q.get("category")) == "weekly"]
        total += p["daily-quests-done"] * sum(daily) / max(1, len(daily))
        total += p["weekly-quests-done"] * sum(weekly) / max(1, len(weekly)) / 7.0
        for entry in (self.rewards.get("playtime") or {}).values():
            if entry.get("repeat"):
                total += (entry.get("rewards") or {}).get("money", 0) * p["hours-per-day"] * 60.0 / entry["minutes"]
        return total

    # ---------------------------------------------------------------- purchases

    def purchases(self):
        c = self.claims["claims"]
        chunk = c.get("cost-per-chunk", 0)
        cosmetic = min([v["price"] for v in self.cosmetics.get("cosmetics", self.cosmetics).values()
                        if isinstance(v, dict) and v.get("price")] or [0])
        forge = self.forge["upgrade"]["money-costs"][:3]
        homes = (self.homes.get("slots") or {}).get("prices", [])
        slots = ((self.warps.get("player-warps") or {}).get("slots") or {}).get("prices", [])
        return [
            ("Claim 8 chunks", 8 * chunk, 8),
            ("Home slot 1", homes[0] if homes else 0, 0),
            ("Create a player warp", self.warps["player-warps"].get("create-cost", 0), 0),
            ("Claim 8 more chunks (16)", 8 * chunk, 8),
            ("Home slot 2", homes[1] if len(homes) > 1 else 0, 0),
            ("Cheapest cosmetic", cosmetic, 0),
            ("Forge a tool to +3", sum(forge), 0),
            ("Warp slot 1", slots[0] if slots else 0, 0),
            ("Home slot 3", homes[2] if len(homes) > 2 else 0, 0),
            ("Claim 16 more chunks (32)", 16 * chunk, 16),
        ]

    def upkeep_per_day(self, chunks):
        u = self.claims.get("upkeep", {})
        if not u.get("enabled"):
            return 0.0
        return max(0, chunks - u.get("free-chunks", 0)) * u.get("cost-per-chunk-per-day", 0)

    def running_costs_per_day(self, chunks):
        p = self.profile["player"]
        home = self.homes.get("teleport", {}).get("cost", 0) * p["homes-teleports-per-day"]
        warp = self.warps.get("teleport", {}).get("cost", 0) * p["warp-teleports-per-day"]
        return home + warp + self.upkeep_per_day(chunks)

    def play(self, job, days=90):
        """Hour-by-hour play of one job. Returns income-per-hour samples and the purchase timeline."""
        per_day = self.profile["player"]["hours-per-day"]
        level, xp, balance, chunks = 1, 0.0, 0.0, 0
        todo = self.purchases()
        done = []
        reached = {}
        cap_cfg = self.jobs_cfg["limits"]["money"]
        for day in range(days):
            earned_actions = 0.0
            for hour in range(per_day):
                money, gained, shop = self.job_hour(job, level)
                cap = formula(cap_cfg, level=level) if cap_cfg != "none" else None
                if cap is not None:
                    money = min(money, max(0.0, cap - earned_actions))
                earned_actions += money
                balance += money + shop + self.salary_hour(job, level)
                xp += gained
                max_level = self.jobs[job].get("max-level", self.jobs_cfg["levels"]["max-level"])
                while level < max_level and xp >= self.xp_needed(job, level):
                    xp -= self.xp_needed(job, level)
                    level += 1
                    reached.setdefault(level, day * per_day + hour + 1)
            balance += self.extras_per_day() - self.running_costs_per_day(chunks)
            while todo and balance >= todo[0][1]:
                name, price, added = todo.pop(0)
                balance -= price
                chunks += added
                done.append((name, price, day + 1, day * per_day + per_day))
        return level, reached, done, todo


def report(w):
    per_day = w.profile["player"]["hours-per-day"]
    print(f"Economy simulation: {per_day} hours of play a day, everything sold in the shop, "
          f"dynamic pricing {'on' if w.shop_cfg['dynamic-pricing']['enabled'] else 'off'}\n")
    print(f"Extra money a day (daily reward, quests, playtime): {w.extras_per_day():,.0f}\n")
    for job in w.profile["jobs"]:
        print(f"== {job}")
        print("  level   hours to reach   actions/h   shop/h   salary/h   total/h")
        _, reached, _, _ = w.play(job, 120)
        for level in (1, 10, 25, 50):
            money, _, shop = w.job_hour(job, level)
            salary = w.salary_hour(job, level)
            hours = "-" if level == 1 else (str(reached[level]) if level in reached else ">" + str(120 * per_day))
            print(f"  {level:>5}   {hours:>14}   {money:>9,.0f}   {shop:>6,.0f}   {salary:>8,.0f}   {money + shop + salary:>7,.0f}")
        _, _, done, left = w.play(job, 120)
        print("  first purchases (day it is paid, hours played):")
        for i, (name, price, day, hours) in enumerate(done, 1):
            print(f"   {i:>2}. {name:<28} {price:>8,.0f}   day {day:>3} ({hours} h)")
        for name, price, _ in left:
            print(f"    -  {name:<28} {price:>8,.0f}   not within 120 days")
        print()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="exit 1 when a job action pays too much on top of its drop")
    parser.add_argument("--jobs-file", help="use this jobs.yml instead of NexusJobs' (to compare an older one)")
    args = parser.parse_args()
    w = World(args.jobs_file)
    if args.check:
        bad = w.check()
        for job, target, money, value in bad:
            print(f"{job}: {target} pays {money} and drops {value:.2f} in the shop ({money / value:.0%})")
        if bad:
            print(f"{len(bad)} action(s) above {w.profile['max-job-share-of-drop']:.0%} of the drop's shop price")
            return 1
        print("every job action pays at most " + f"{w.profile['max-job-share-of-drop']:.0%} of its drop's shop price")
        return 0
    report(w)
    return 0


if __name__ == "__main__":
    sys.exit(main())
