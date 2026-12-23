# Market Mind AI: personal intraday trading assistant (Android)

Decision-support app for **intraday NSE stocks and Nifty / Bank Nifty options**. Read-only: it never places orders.

## Tabs
- **Advisor:** one plain-language game plan. Scans the indices and your watchlist, then says what to do right now (stand down / wait / no clear edge / selective), your next steps, up to 3 setups to review (entry, stop, targets, size), guidance for each open trade (hold, trail, book half, exit), an options idea matching the index bias, and cautions (volatility, choppy market, news tone, losing streak). Rule-based, not a prediction.
- **Market:** two sub-tabs. *SMA Screener* (the idea from the Zerodha Varsity "first algo" video): daily fast/slow SMA crossover (default 6/30, editable) across the indices and watchlist, with fresh BUY/SELL flags, uptrend/downtrend filters and a quick history check (trades, win rate, return vs buy and hold, before costs). Fresh crossovers also appear in the Advisor and trigger a background alert. *Watchlist*: live prices (Upstox API, every 5 s), trading-session guide for the IST day, discipline dashboard (P&L, trades, loss streak), watchlist.
- **Analyze:** candlestick chart (1m/5m/15m) with volume, EMA 9/21, VWAP, pivots; signal meter with reasons; multi-timeframe trend; market regime (trending vs choppy) and volatility; RSI, MACD, Bollinger, Supertrend; candlestick patterns; previous-day pivots, CPR and gap; auto trade plan (entry, stop, T1, T2, room to next level, trailing rule); 8-point pre-trade checklist with an A/B/C grade; Monte Carlo what-if.
- **Options:** Black-Scholes pricing, Greeks, implied volatility from your premium, breakeven and chance of profit, strike ladder, what-if grid with time decay and IV change, lot sizing from your stop.
- **Trades:** open positions with live P&L, R-multiple, stop/+1R/target alerts and breakeven button; journal with emotion tags, equity curve, expectancy, profit factor, drawdown, average R; position-size calculator.
- **Trades > Paper:** an **auto paper trader** with virtual money and two accounts: stocks, and futures and options. Each scan scores every index and watchlist stock, compares the stock, option and future for the setups that pass, and takes at most one trade per account. Options are only bought, never sold. It never sends a real order. It also shows the risk limits, the setups it said no to and what the price did next, results by strategy, score, market, time and exit, and a test of whether higher scores really did better.
- **More:** price alerts, news headlines, settings (capital, risk %, daily loss, max trades, loss-streak limit, Upstox token) and **background alerts**.

## Setup score
0 to 100: market trend 20, price action 15, volume 15, options OI and PCR 15, support and resistance 10, India VIX 10, global markets 10, news 5. Missing or old data earns no points. The score counts agreement between checks. **It is not a chance of winning.** Trades are blocked when the live price is over 60 seconds old or the chart is over 5 minutes old. The minimum score to trade is 80 by default (More > Settings).

## Data and history
- FYERS Standard allows 5,000 data requests a day. The app counts its requests, stays under the limits, and stops scanning before it stops checking stops.
- Finished paper trades are written to a permanent file on the phone. Resetting an account or updating the app does not remove them. Uninstalling does, so use More > Settings > Backup first.
- A strategy is only suggested for pausing after 30 trades plus 10 later ones, and only with your approval.
- Not available: Gift Nifty, FII and DII flows, futures with an Upstox login. Futures margin is an estimate.

## Background alerts
Turn on More > Settings > "Watch the market for me". A foreground service (persistent notification) polls Upstox every 15 s during market hours and sends phone notifications for price alerts, stop / +1R / target of tracked trades, and setups at your minimum score (scanned every minute, 9:30 to 15:00 IST, respecting your daily rules, 45-minute cooldown per stock). It restarts after reboot. Set battery use to Unrestricted for reliability. It never places orders.

Without an Upstox token the app runs in **demo mode** with simulated prices.

## Setup
1. Install the APK from the repo's Releases page.
2. In the app: More > Settings. Paste your Upstox token, set capital, risk and discipline rules.
   For FYERS, enter your App ID and App Secret once, then tap **Connect FYERS** each trading day and log in. The token is picked up automatically.
3. Verify the instrument keys of watchlist stocks (`NSE_EQ|<ISIN>`); add your own with "+ Add stock".

## Build
GitHub Actions (`.github/workflows/build-apk.yml`) runs the tests, builds `MarketMindAI.apk` on every push to `main` and publishes it as a GitHub Release. Two repository secrets give every build the same signature, so updates install over the old version: `SIGNING_KEY_BASE64` (a PKCS12 keystore with the alias `marketmind`) and `SIGNING_PASSWORD`.

## Limits
Signals are rule-based maths on recent prices, not predictions or advice. Option values are Black-Scholes estimates. No order placement. Trading can lose money quickly.
