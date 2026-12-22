# Market Mind AI: personal intraday trading assistant (Android)

Decision-support app for **intraday NSE stocks and Nifty / Bank Nifty options**. Read-only: it never places orders.

## Tabs
- **Advisor:** one plain-language game plan. Scans the indices and your watchlist, then says what to do right now (stand down / wait / no clear edge / selective), your next steps, up to 3 setups to review (entry, stop, targets, size), guidance for each open trade (hold, trail, book half, exit), an options idea matching the index bias, and cautions (volatility, choppy market, news tone, losing streak). Rule-based, not a prediction.
- **Market:** two sub-tabs. *SMA Screener* (the idea from the Zerodha Varsity "first algo" video): daily fast/slow SMA crossover (default 6/30, editable) across the indices and watchlist, with fresh BUY/SELL flags, uptrend/downtrend filters and a quick history check (trades, win rate, return vs buy and hold, before costs). Fresh crossovers also appear in the Advisor and trigger a background alert. *Watchlist*: live prices (Upstox API, every 5 s), trading-session guide for the IST day, discipline dashboard (P&L, trades, loss streak), watchlist.
- **Analyze:** candlestick chart (1m/5m/15m) with volume, EMA 9/21, VWAP, pivots; signal meter with reasons; multi-timeframe trend; market regime (trending vs choppy) and volatility; RSI, MACD, Bollinger, Supertrend; candlestick patterns; previous-day pivots, CPR and gap; auto trade plan (entry, stop, T1, T2, room to next level, trailing rule); 8-point pre-trade checklist with an A/B/C grade; Monte Carlo what-if.
- **Options:** Black-Scholes pricing, Greeks, implied volatility from your premium, breakeven and chance of profit, strike ladder, what-if grid with time decay and IV change, lot sizing from your stop.
- **Trades:** open positions with live P&L, R-multiple, stop/+1R/target alerts and breakeven button; journal with emotion tags, equity curve, expectancy, profit factor, drawdown, average R; position-size calculator.
- **Trades > Paper:** an **auto paper trader**. With the switch on, a background service decides buys and sells on live data with virtual money: grade-A setups that agree with the index trend, risk-based size, stop, target, half booked at +1R, trailing, signal-flip exit and 15:15 square-off, with estimated costs and slippage. It keeps an account, equity curve, scorecard (win rate, profit factor, expectancy, drawdown, average R, by exit reason) and a decision log. It also **paper trades options**: on a grade-A Nifty or Bank Nifty signal it buys an ATM call or put from the live Upstox option chain (real lot size, nearest expiry at least a day away), with premium stop/target mapped from the index plan via delta. Buy-only, estimated option costs. It never sends a real order.
- **More:** price alerts, news headlines, settings (capital, risk %, daily loss, max trades, loss-streak limit, Upstox token) and **background alerts**.

## Background alerts
Turn on More > Settings > "Watch the market for me". A foreground service (persistent notification) polls Upstox every 15 s during market hours and sends phone notifications for price alerts, stop / +1R / target of tracked trades, and A-grade setups (scanned every minute, 9:30 to 15:00 IST, respecting your daily rules, 45-minute cooldown per stock). It restarts after reboot. Set battery use to Unrestricted for reliability. It never places orders.

Without an Upstox token the app runs in **demo mode** with simulated prices.

## Setup
1. Install the APK from the repo's Releases page.
2. In the app: More > Settings. Paste your Upstox token, set capital, risk and discipline rules.
   For FYERS, enter your App ID and App Secret once, then tap **Connect FYERS** each trading day and log in. The token is picked up automatically.
3. Verify the instrument keys of watchlist stocks (`NSE_EQ|<ISIN>`); add your own with "+ Add stock".

## Build
GitHub Actions (`.github/workflows/build-apk.yml`) builds `MarketMindAI.apk` on every push to `main` and publishes it as a GitHub Release.

## Limits
Signals are rule-based maths on recent prices, not predictions or advice. Option values are Black-Scholes estimates. No live option chain, no background alerts, no order placement. Trading can lose money quickly.
