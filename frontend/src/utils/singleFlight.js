export function claimRequest(gate) {
  if (gate.active) {
    return false
  }
  gate.active = true
  return true
}

export function releaseRequest(gate) {
  gate.active = false
}
