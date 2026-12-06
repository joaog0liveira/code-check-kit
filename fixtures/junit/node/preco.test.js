const test = require("node:test");
const assert = require("node:assert");
const { total } = require("./preco");

test("multiplica preço e quantidade", () => assert.strictEqual(total(10, 3), 30));

test("recusa preço negativo, sempre", () => assert.throws(() => total(-1, 1), RangeError));
