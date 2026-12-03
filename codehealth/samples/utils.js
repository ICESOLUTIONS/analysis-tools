#!/usr/bin/env node
'use strict';

const EMAIL = /^[^@\s]+@[^@\s]+\.[a-z]{2,}$/i;   // a regex with braces { and slashes

export function isEmail(value) {
  return EMAIL.test(value);
}

export const greet = (name) => {
  return `Hello ${name ? name : 'world'} { not a brace }`;
};

class Cart {
  #items = [];

  add(item) {
    this.#items.push(item);
    return this;
  }

  get total() {
    return this.#items.reduce((sum, i) => sum + (i.price ?? 0), 0);
  }
}

export default Cart;
