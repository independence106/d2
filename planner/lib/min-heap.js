"use strict"

class MinHeap {
  constructor () {
    this.items = []
    this.order = 0
  }

  get size () {
    return this.items.length
  }

  push (value, priority) {
    const item = { value, priority, order: this.order++ }
    this.items.push(item)
    this.bubbleUp(this.items.length - 1)
  }

  pop () {
    if (this.items.length === 0) return null
    const first = this.items[0]
    const tail = this.items.pop()
    if (this.items.length > 0) {
      this.items[0] = tail
      this.bubbleDown(0)
    }
    return first.value
  }

  compare (a, b) {
    return a.priority - b.priority || a.order - b.order
  }

  bubbleUp (index) {
    while (index > 0) {
      const parent = (index - 1) >> 1
      if (this.compare(this.items[parent], this.items[index]) <= 0) break
      const tmp = this.items[parent]
      this.items[parent] = this.items[index]
      this.items[index] = tmp
      index = parent
    }
  }

  bubbleDown (index) {
    const length = this.items.length
    while (true) {
      const left = index * 2 + 1
      const right = left + 1
      let smallest = index
      if (left < length && this.compare(this.items[left], this.items[smallest]) < 0) {
        smallest = left
      }
      if (right < length && this.compare(this.items[right], this.items[smallest]) < 0) {
        smallest = right
      }
      if (smallest === index) break
      const tmp = this.items[index]
      this.items[index] = this.items[smallest]
      this.items[smallest] = tmp
      index = smallest
    }
  }
}

module.exports = { MinHeap }
