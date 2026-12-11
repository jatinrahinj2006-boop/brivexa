/// 64-packet sliding anti-replay window for unordered UDP input streams.
#[derive(Debug, Clone, Default)]
pub struct ReplayWindow {
    highest_seq: u64,
    bitmap: u64,
    initialized: bool,
}

impl ReplayWindow {
    pub fn new() -> Self {
        Self::default()
    }

    /// Checks and updates the window. Sequence 0 is rejected (non-zero monotonic sequences only).
    /// Returns `true` if the packet is fresh and accepted, `false` if duplicate or too old.
    pub fn check_and_accept(&mut self, seq: u64) -> bool {
        if seq == 0 {
            return false;
        }
        if !self.initialized {
            self.initialized = true;
            self.highest_seq = seq;
            self.bitmap = 1;
            return true;
        }
        if seq > self.highest_seq {
            let shift = seq - self.highest_seq;
            self.bitmap = if shift >= 64 {
                1
            } else {
                (self.bitmap << shift) | 1
            };
            self.highest_seq = seq;
            true
        } else {
            let diff = self.highest_seq - seq;
            if diff >= 64 {
                return false;
            }
            let mask = 1u64 << diff;
            if (self.bitmap & mask) != 0 {
                return false;
            }
            self.bitmap |= mask;
            true
        }
    }

    pub fn highest_seq(&self) -> u64 {
        self.highest_seq
    }
}
