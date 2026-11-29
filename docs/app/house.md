---
title: The house page
description: Live flows, the energy flow, the energy chart, earnings, prices and the home battery, stacked as boxes.
order: 3
section: The pages
---

# The house page

The house page shows the whole home: the sun, the grid, the home battery, the car and the heating. It needs
SpotNav 3.0 or newer in Home Assistant and a charger on a site. It learns from the grid meter alone, so it is there
even without a battery or solar.

![The house page](../images/app-house.png)

The page is a stack of boxes, scrolled like the charger page. A box with nothing to show is left out. The Home
Assistant card shows the same views as tabs.

## The heading

The heading says **House** and what the battery does now, for example *Holding*, *Discharging*, *Charging from the
sun* or *Idle*.

- **Test** after the name means SpotNav controls nothing here yet. It plans and shows what it would do, but sends
  nothing. Tap **Test** for the explanation. A home battery is controlled only once battery control is turned on in
  Home Assistant.
- **Own control** means the battery runs its own optimiser (for example a maker's AI mode). SpotNav plans beside it
  only to compare, and writes nothing to it.
- **Details** (the **i**) opens the [details sheet](#details).

## Now

![The Now box](../images/app-house-now.png)

- **At the top:** how much of the power is your own now, the price now, and one sentence on what the power does.
- **A live drawing** with the house in the middle and the sun, the grid, the battery and the car around it, those the
  site has. The ring around the house shows its heat, its pool, spa and sauna, and the rest. A line is wider the more
  power it carries, and its arrows show which way. They stand still when the phone's animations are off. **≈** marks
  an estimated figure. The ring around the battery is its charge level.
- **Beside each part:** what it does now and today's kWh: the sun's, bought and sold, in and out of the battery, and
  charged to the car. Under the house is its own day, without the car.
- **The battery's plan** in words. In test it reads *Only testing so far · SpotNav would …*.
- **Notes** you can act on, for example a figure SpotNav had to assume so far.

If the live figures stop coming (three reads in a row without an answer), they are taken away, so an old power is
never shown as now.

## The period picker

Under the Now box, one picker chooses the period for every box below it: **Day**, **Month** or **Year**, with arrows
to step back and forward. Tap the date to choose one. Nothing after today can be chosen. The running period is read
again every minute.

## Energy flow

![The Energy flow box](../images/app-house-flow.png)

A diagram of where the energy came from and where it went in the period: sun, grid and battery on one side, house,
car, heat, battery and grid on the other. Where there is no diagram, tiles show the totals instead. A tile is never
shown for 0 kWh.

Tap **House** (or **Heat**) for **What the house used**: a pie of the house's own metered devices, with the rest as
*Unknown*. The devices come from Home Assistant's Energy dashboard, under **Individual devices**.

The meters do not say which source fed which use. SpotNav counts the sun to the house first, then the car, the
battery and the grid. The note under the diagram says so.

## Energy chart

For a day: the house's load per hour (measured before now, lighter for the forecast after), the sun as an area, and
the heat. A line over the bars is the forecast, the median. Once enough hours have been scored, a band around it shows
where an hour usually lands, from the 10th to the 90th percentile. The car is hidden at first; tap it in the legend to
show it. Its planned charge is then a lighter bar on the hours ahead, at the same times as in the Plan. The median,
the band and the planned charge need SpotNav for Home Assistant 3.0.0b10.

For a month or a year: a bar per day or per month. A line under the chart says what the period cost, what it would
have cost without the battery and what the sun gave, as far as they are known. A part that covers fewer days says how
many. Tap the line for the details.

Tap or drag on the chart for an hour's figures. Tap a part in the legend to hide or show it. The app remembers
the choice.

## Earnings

![The Earnings box](../images/app-house-earnings.png)

What was earned, per part, as stacked bars: **Arbitrage (battery)**, **Battery, own control**, **Heat** and **Car**.
The headline is the sum of the parts shown.

While SpotNav does not control the battery, a hatched part **SpotNav would have saved** shows what its plan would
have saved. That figure is worked out each night, after the day is over.

- The car's saving is counted on the day (or in the hour) its charge started.
- The heat's saving is an estimate for the whole day.

## Price and battery

For a day only: the buy price with every fee and the sell price per hour, and the battery's charge level (dashed
where it is the plan). It is shown where the site has a battery or prices. Where the price already includes tax or
fees, the sell price may not be known: only the buy price is shown then, and the battery never sells. Set **Fixed
price for sold power** under **Settings → Electricity price** to change that.

## Details

The **i** in the heading opens the details for the period chosen in the picker:

- **Money**: the electricity cost, and what the battery and the sun saved, against the same days without them.
  Where the site has solar but no battery, it shows *The sun saved* (the sun's value) instead, over its own number of
  days where fewer than the period's days could be valued, and a note when some of those days are estimated from the
  hourly statistics.
- **SpotNav saved**: in total, and for the battery, the car and the heat (estimated). A part SpotNav did not control
  is left out.
- **The battery's ways against self-consumption**: each battery mode planned on the same measured load and sun,
  and what the battery really did.
- **Share of perfect**: how close the battery came to the best possible in hindsight, with the same rules.
- **Forecast errors**: the house load, the sun and the battery level.
- **Day by day**, and **How it is counted** with the **Sources** SpotNav uses (weather, outdoor temperature,
  holidays, solar forecast, heat pump meter, battery).

The nightly reviews behind the savings and forecast errors are kept for 30 days.
