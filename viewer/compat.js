"use strict";

// Load before PDF.js, including its in-page worker. Older Android WebViews
// parse the legacy distribution but do not necessarily expose these APIs.
if (typeof Promise.withResolvers !== "function") {
  Object.defineProperty(Promise, "withResolvers", {
    configurable: true, writable: true,
    value: function withResolvers() {
      let resolve, reject;
      const promise = new this((res, rej) => { resolve = res; reject = rej; });
      return { promise, resolve, reject };
    },
  });
}

if (typeof AbortSignal.any !== "function") {
  Object.defineProperty(AbortSignal, "any", {
    configurable: true, writable: true,
    value: function any(signals) {
      const controller = new AbortController();
      const inputs = Array.from(signals);
      const onAbort = () => {
        const source = inputs.find(signal => signal.aborted);
        for (const signal of inputs) signal.removeEventListener("abort", onAbort);
        controller.abort(source?.reason);
      };
      if (inputs.some(signal => signal.aborted)) onAbort();
      else for (const signal of inputs) signal.addEventListener("abort", onAbort, { once: true });
      return controller.signal;
    },
  });
}
