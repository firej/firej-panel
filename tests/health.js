const assert = require("node:assert/strict");
const vm = require("node:vm");
const probe = require("node:fs").readFileSync(0, "utf8");

function stalled(elements, pathname = "/panel/office") {
    const document = {
        querySelector(selectors) {
            for (const selector of selectors.split(",")) {
                if (elements[selector]) return elements[selector];
            }
            return null;
        }
    };
    return vm.runInNewContext(probe, { document, location: { pathname } });
}

assert.equal(stalled({ "home-assistant": {} }), true);
assert.equal(stalled({ "#ha-launch-screen": {} }), true);
assert.equal(stalled({ "home-assistant": { hass: { connected: false } } }), true);
assert.equal(stalled({ "home-assistant": { hass: { connected: true } } }), false);
assert.equal(stalled({ "home-assistant": {} }, "/auth/authorize"), false);
assert.equal(stalled({ "home-assistant": {}, "input[type=password]": {} }), false);
assert.equal(stalled({ "ha-onboarding": {}, "ha-launch-screen": {} }), false);
assert.equal(stalled({}), false);
console.log("Passed URL validation, wake history and Home Assistant health checks.");
