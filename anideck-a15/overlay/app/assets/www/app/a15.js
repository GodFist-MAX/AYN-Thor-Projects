/* For the test report: how often, and for how long, the page was too busy to answer a touch (over 50 ms). */
'use strict';
new PerformanceObserver((list) => {
  const ms = list.getEntries().map((e) => e.duration);
  AniDeck.busy(ms.length, ms.reduce((a, b) => a + b, 0), Math.max(...ms));
}).observe({ type: 'longtask', buffered: true });
