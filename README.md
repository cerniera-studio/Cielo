# Cielo

The weather for the Galaxy Z Fold 8 Ultra, rewritten from Brolly (the October web app) as a native
Android app under Bellezza Necessaria. Ferguson Consultancy Designs.

## What it shows

- **The glance:** the temperature in Italiana, then the one thing worth knowing about the next
  twelve hours ("Rain likely from 16:00", "Dry for the next twelve hours").
- **The day:** one continuous temperature curve. Slide a finger along it and the screen travels to
  that hour; the line yields under the finger. Rain is a bead per hour, as full as its chance.
  The axis is lit between sunrise and sunset.
- **The week:** seven days on one scale. Tap a day and the curve flows into that day's hours.
- **Now:** wind, sun and feels-like always; rain, UV, air quality and visibility only on days
  they matter. Settings has the units: °C or °F; mph, km/h or m/s; visibility is a word, from Very poor to
  Excellent (the Met Office's scale), with the distance beneath it in fog.
- **Approdo** (10 Dec 2026): when the next diary event has a place, one line at the foot of the
  glance gives the weather there at the event's time ("Manchester at 14:00 · 9°, light rain, 70%
  chance"). The event and its place come from Partenza (hosted by Fold Widgets, through the Kit);
  Cielo reads no calendar. On the page for where you are, or the first page. A switch in Settings.

- **Schiarita** (19 Dec 2026): on a day of broken rain, the second line names the dry hours between
  two spells ("Dry 12:00 to 16:00, between the rain"), and they are lit on the day's curve. At
  least two hours, within the glance's twelve; "Mostly dry" when an hour is near the limit. Part of
  Arrange by today; dry, steadily wet and one-spell days are unchanged.

- **Indomani** (2 Jan 2027): from the place's own sunset until midnight, one line with tomorrow's
  daytime weather ("Tomorrow 9° · rain likely from 13:00"): the warmest hour between sunrise and
  sunset, and the glance's graded words for those hours. On a glass with no room for another line (the
  cover held sideways) it stands in for the second line, so nothing else moves. A switch in Settings.

- **Esordio** (22 Dec 2026): the first time Cielo opens on a phone with no places, it asks where to
  look, "Where I am" or a search, over an empty sky: the day's line with no day on it, and an open
  ring at now where the sun will seat. °C or °F, and mph or km/h, come from the phone's region until
  chosen in Settings. A phone that already had Cielo keeps its places and units.

## The light

The screen has one light, and the sky sets every property of it: it sits where the sun is between
sunrise and sunset, grows with the sun's height, dims and spreads under cloud, cools in rain, and
is a faint ember at night.

## The fold

Unfolding, the page re-forms in two columns that come out of the crease, nearest first; folding,
it comes in from the cover's hinge edge. The day's line draws through and the sun seats at now:
the one climax. A fast fold (read from the hinge sensor) plays a shorter entrance with less
ornament. A rotation is not a fold and plays nothing.

### Half open (flex mode, 23 Dec 2026)

Stood half open with the crease running across, like a small laptop, Cielo splits at the hinge: the
upright half is for reading (the sky, a larger figure, the glance, the day's most relevant tiles),
the flat half is for the hand (the day's curve and the week, Places and Settings at the foot).
Nothing sits on the crease and there is nothing to scroll to. The posture is read from the hinge
(Jetpack WindowManager), never from the window's shape, and only once the phone is held there for
about half a second. Flat, folded, or half open like a book, nothing changes. See `Flex.kt`.

## Gestures

| Gesture | Does |
|---|---|
| Slide on the curve | Travel through the hours |
| Tap a day | That day's curve; tap again or *Back to today* to return |
| Swipe sideways | The next place; the page stretches and gathers like a membrane |
| Pull down | Refresh, and where you are: the hairline at the top fills; a tap and a soft note when release will refresh, a bead of light while it fetches, a lower note when it lands |
| Tap the place name | Places: search, use my location, remove |

## Building

GitHub Actions builds a debug APK on every push (Actions → Build APK → Cielo-apk) and runs the
launch test on an emulator, with screenshots on the `screens` branch. One fixed debug key, so each
build installs over the last.

Weather data by [Open-Meteo.com](https://open-meteo.com/), CC BY 4.0. Fonts: Jost and Italiana
(SIL Open Font License, in `app/src/main/assets/fonts`).

Brolly, the web app, now lives on the `gh-pages` branch, still served at the same address.
