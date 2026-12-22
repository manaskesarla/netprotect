# Step 11: Weakest path score

**Goal:** find the route through the home with the lowest estimated chance of being noticed.

- **Needs:** [step 9](09-coverage-map.md)
- **Used by:** steps 12 and 16
- **Technology:** TypeScript, Dijkstra's algorithm, Web Worker, Vitest

It uses sample houses and placements. No ML, phones or cloud are needed.

## What the user sees

> **Weakest path: 0 out of 100**
> Front door to Bedroom. About 16 seconds, with no sensor on the route.
> **Suggested fix:** move Hallway phone to face the front door.

The score is the estimated chance of detection. Higher is better. **It compares layouts and does not guarantee safety.** Show this beside every score.

## Starting values

| Item | Value |
|---|---|
| Walking speed | 1.4 m per second |
| Camera chance of detection | 60% per second up to 2 m, falling to 10% at its maximum range |
| Vibration sensor | 90% for each opening attempt |
| Highest single chance | 99% |

These are assumptions. Replace them with your measured results from steps 6 and 13 later.

## The formula

If the chance of detection per second is `q`, the cost of spending `t` seconds there is:

```text
cost = -t × ln(1 - q)
```

For a one-time sensor with chance `p`, the cost is `-ln(1 - p)`. Add all costs along the route, then:

```text
score = 100 × (1 - e^(-total cost))
```

This lets a shortest-path algorithm find the route with the lowest chance of detection. It assumes that sensors act independently, which isn't always true.

## Tasks

### 11.1 Choose entries and protected rooms

1. Suggest outside doors and windows as entries.
2. Let the owner remove any that can't be used.
3. Let them choose up to three rooms to protect.
4. Use the walkable square closest to the room's centre as the target.

**Check:** a plan with no entry or target gives a clear message.

### 11.2 Build the movement map

1. Use each unblocked 25 cm square as a point.
2. Connect it to its eight neighbours.
3. Don't allow movement through walls, furniture or diagonally around a blocked corner.
4. Connect rooms only through openings.
5. Calculate the time for each move from its distance.

**Check:** every route in the sample houses uses a real opening.

### 11.3 Add time for openings

1. Add `openSeconds` when a closed door or window is crossed.
2. While it is being opened, use the detection chance of the square in front of it.
3. Treat outside entries as unseen, unless a sensor is attached. This is cautious because the plan doesn't cover the garden or street.

**Check:** changing the door time changes the route time by the same amount.

### 11.4 Add detection chances

1. Read the cameras and distances saved by the coverage map.
2. Calculate the chance per second for each camera.
3. Add the costs of all cameras that see a square.
4. Add the vibration sensor cost to its opening.
5. Ignore phones that aren't working when the owner selects "Current status".

**Check:** adding a sensor never lowers the best route's cost.

### 11.5 Find the weakest route

1. Use Dijkstra's algorithm from all entries at once.
2. Find the lowest-cost route to each protected room.
3. Add 0.000001 cost per second so equal routes favour the faster one. Leave this small extra amount out of the displayed score.
4. Save the points, times, openings and cost.
5. Run the calculation in a Web Worker.

**Check:** the five-room home finishes within 2 seconds on the viewer phone.

### 11.6 Explain the result

Show:

- entry and target
- total time
- time spent outside every camera's view
- first place where detection is possible
- sensors along the route
- final score

**Check:** the displayed total matches the saved route details.

### 11.7 Suggest a better layout

1. Try the phone positions produced by step 10, or a small list of wall positions if step 10 isn't ready.
2. Recalculate the weakest route for each one.
3. Suggest the option with the highest worst-case score.
4. Show the score and coverage before and after.

**Check:** a suggestion that helps one route but creates a weaker one is rejected.

### 11.8 Protect the results

1. Allow only the owner to read saved results.
2. Keep results off lock screens and notifications.
3. Mark them out of date when the house or placements change.

**Check:** access tests refuse non-owner accounts.

## Worked examples

Use the two-room sample. Go from the middle of the front door at `[0, 1.5]` to `[6, 1.5]`, along a straight 6 m line:

```text
10 s front door + 2.86 s hall + 2 s bedroom door + 1.43 s bedroom = 16.29 s
```

| Sensors | Expected score |
|---|---|
| None | 0 |
| A test sensor that gives 20% per second in the hall only | 66 |
| A 90% vibration sensor on the front door | 90 |
| Both | 97 |

The hall sensor applies for 4.86 seconds: walking through the hall and opening the bedroom door. Squares can make a route slightly longer, so allow a small difference in time.

## Tests

- All four worked examples
- A home where the longest route is the least watched
- Two entries, no route, equal routes and an offline camera
- Random small maps compared with a simple method that checks every route

## Not in this step

Animation, predicting what a real person would do or giving a guaranteed security rating.

## Done when

- [ ] Every worked example passes.
- [ ] Routes never cross walls or furniture.
- [ ] Adding a sensor never lowers the score.
- [ ] A suggested move improves the weakest result.
- [ ] Limits are shown and results are owner-only.
