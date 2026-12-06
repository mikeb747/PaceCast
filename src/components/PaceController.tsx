import React, { useState, useEffect, useRef } from 'react';
import {
  RotateCcw,
  Delete,
  CornerDownLeft,
  Layers,
  X,
  Check,
} from 'lucide-react';
import {
  clampSpeed,
  formatPace,
  formatPaceMile,
  kmhToMph,
  mphToKmh,
  roundToTenth,
  getDisplayPresetSpeed,
  formatPresetSpeed,
  PaceTransitionManager,
  MIN_SPEED_KMH,
  MAX_SPEED_KMH,
  DEFAULT_SPEED_KMH,
  DEFAULT_PREVIOUS_SPEED_KMH,
  DEFAULT_SPEED_PRESETS,
  MAX_PRESET_SPEED_KMH,
  clampPresetSpeed,
  UnitSystem,
} from '../utils/pacecast-logic';

const HOLD_DELAY = 450;
const HOLD_REPEAT = 190;

interface PaceControllerProps {
  isBroadcasting: boolean;
  onToggleBroadcasting: () => void;
}

export const PaceController: React.FC<PaceControllerProps> = ({
  isBroadcasting,
  onToggleBroadcasting,
}) => {
  // Speed states (persisted in localStorage across page refreshes)
  const [speed, setSpeed] = useState<number>(() => {
    const saved = localStorage.getItem('pacecast-speed');
    if (saved !== null && saved !== '' && Number.isFinite(Number(saved))) {
      return clampSpeed(Number(saved));
    }
    return DEFAULT_SPEED_KMH;
  });

  const [previousSpeed, setPreviousSpeed] = useState<number>(() => {
    const saved = localStorage.getItem('pacecast-previous-speed');
    if (saved !== null && saved !== '' && Number.isFinite(Number(saved))) {
      return clampSpeed(Number(saved));
    }
    return DEFAULT_PREVIOUS_SPEED_KMH;
  });

  const [keypadValue, setKeypadValue] = useState<string>('');

  // Live clock displayed to the right of PaceCast
  const [currentTime, setCurrentTime] = useState<string>(() => {
    const now = new Date();
    return now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
  });

  // Live battery percentage indicator in top right (#4ade80)
  const [batteryLevel, setBatteryLevel] = useState<number>(55);

  // Preview state for the Android Dynamic Island overlay when minimised while broadcasting
  const [dynamicIslandPreview, setDynamicIslandPreview] = useState<boolean>(false);

  useEffect(() => {
    const updateClock = () => {
      const now = new Date();
      setCurrentTime(
        now.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false })
      );
    };
    updateClock();
    const id = window.setInterval(updateClock, 1000);
    return () => window.clearInterval(id);
  }, []);

  useEffect(() => {
    let batteryManager: any = null;
    const updateBattery = () => {
      if (batteryManager && typeof batteryManager.level === 'number') {
        const pct = Math.round(batteryManager.level * 100);
        if (pct > 0 && pct <= 100) {
          setBatteryLevel(pct);
        }
      }
    };
    if (typeof navigator !== 'undefined' && 'getBattery' in navigator) {
      (navigator as any)
        .getBattery()
        .then((bm: any) => {
          batteryManager = bm;
          updateBattery();
          bm.addEventListener('levelchange', updateBattery);
        })
        .catch(() => {});
    }
    return () => {
      if (batteryManager && batteryManager.removeEventListener) {
        batteryManager.removeEventListener('levelchange', updateBattery);
      }
    };
  }, []);

  // Unit System state ('metric' km/h & /km <-> 'imperial' mph & /mi)
  const [unitSystem, setUnitSystem] = useState<UnitSystem>(() => {
    const saved = localStorage.getItem('pacecast-unit-system');
    return saved === 'imperial' || saved === 'metric' ? saved : 'metric';
  });

  const unitSystemRef = useRef<UnitSystem>(unitSystem);
  useEffect(() => {
    unitSystemRef.current = unitSystem;
    localStorage.setItem('pacecast-unit-system', unitSystem);
  }, [unitSystem]);

  const toggleUnitSystem = () => {
    setUnitSystem((prev) => {
      const next = prev === 'metric' ? 'imperial' : 'metric';
      unitSystemRef.current = next;
      localStorage.setItem('pacecast-unit-system', next);
      return next;
    });
  };

  // Dynamic 6 Presets (stored in localStorage)
  const [presets, setPresets] = useState<number[]>(() => {
    const saved = localStorage.getItem('pacecast-presets');
    if (saved) {
      try {
        const parsed = JSON.parse(saved);
        if (Array.isArray(parsed) && parsed.length === 6) {
          const normalized = parsed.map((p) => clampPresetSpeed(Number(p)));
          const isOldDefault =
            JSON.stringify(normalized) === JSON.stringify([5, 8, 10, 12, 15, 16.8]);
          if (!isOldDefault) {
            return normalized;
          }
        }
      } catch {
        // fallback
      }
    }
    return DEFAULT_SPEED_PRESETS;
  });

  const presetsRef = useRef(presets);
  useEffect(() => {
    presetsRef.current = presets;
    localStorage.setItem('pacecast-presets', JSON.stringify(presets));
  }, [presets]);

  // Preset long-press and editing modal state
  const [editingPresetIndex, setEditingPresetIndex] = useState<number | null>(null);
  const [presetEditBuffer, setPresetEditBuffer] = useState<string>('');
  const presetHoldTimeout = useRef<number | null>(null);
  const presetHoldFired = useRef<boolean>(false);

  function handlePresetPointerDown(index: number) {
    presetHoldFired.current = false;
    if (presetHoldTimeout.current !== null) {
      window.clearTimeout(presetHoldTimeout.current);
    }
    presetHoldTimeout.current = window.setTimeout(() => {
      presetHoldFired.current = true;
      if (typeof navigator !== 'undefined' && navigator.vibrate) {
        navigator.vibrate(60);
      }
      openEditPreset(index);
    }, 1000);
  }

  function handlePresetPointerUp(index: number) {
    if (presetHoldTimeout.current !== null) {
      window.clearTimeout(presetHoldTimeout.current);
      presetHoldTimeout.current = null;
    }
    if (!presetHoldFired.current) {
      const targetSpeed = presetsRef.current[index];
      choosePreset(targetSpeed);
    }
  }

  function handlePresetPointerCancel() {
    if (presetHoldTimeout.current !== null) {
      window.clearTimeout(presetHoldTimeout.current);
      presetHoldTimeout.current = null;
    }
  }

  function openEditPreset(index: number) {
    setEditingPresetIndex(index);
    const displayVal = getDisplayPresetSpeed(
      presetsRef.current[index],
      unitSystemRef.current
    );
    setPresetEditBuffer(displayVal.toFixed(1));
  }

  function closeEditPreset() {
    setEditingPresetIndex(null);
    setPresetEditBuffer('');
  }

  function getMaxPresetInActiveUnit(): number {
    return unitSystemRef.current === 'metric'
      ? MAX_PRESET_SPEED_KMH
      : roundToTenth(kmhToMph(MAX_PRESET_SPEED_KMH));
  }

  function handlePresetKeypadPress(key: string) {
    if (key === 'backspace') {
      setPresetEditBuffer((prev) => prev.slice(0, -1));
      return;
    }

    const maxAllowed = getMaxPresetInActiveUnit();
    setPresetEditBuffer((current) => {
      if (key === '.' && current.includes('.')) return current;
      if (current.includes('.') && current.split('.')[1].length >= 1) return current;

      const next = current === '0' && key !== '.' ? key : current + key;
      const num = Number(next);
      if (Number.isFinite(num) && num > maxAllowed) {
        return current;
      }
      return next.slice(0, 4);
    });
  }

  function handlePresetNudge(delta: number) {
    const current = Number(presetEditBuffer) || 0;
    const maxAllowed = getMaxPresetInActiveUnit();
    const next = Math.min(Math.max(roundToTenth(current + delta), 0), maxAllowed);
    setPresetEditBuffer(next.toFixed(1));
  }

  function saveEditedPreset() {
    if (editingPresetIndex === null) return;
    const num = Number(presetEditBuffer);
    if (!Number.isFinite(num)) return;

    let clampedKmh: number;
    if (unitSystemRef.current === 'imperial') {
      const existingKmh = presetsRef.current[editingPresetIndex];
      const existingMph = getDisplayPresetSpeed(existingKmh, 'imperial');
      if (Math.abs(existingMph - roundToTenth(num)) < 1e-6) {
        clampedKmh = existingKmh;
      } else {
        clampedKmh = clampPresetSpeed(mphToKmh(roundToTenth(num)));
      }
    } else {
      clampedKmh = clampPresetSpeed(num);
    }

    const updated = [...presetsRef.current];
    updated[editingPresetIndex] = clampedKmh;
    presetsRef.current = updated;
    setPresets(updated);
    localStorage.setItem('pacecast-presets', JSON.stringify(updated));
    closeEditPreset();
  }

  // PaceTransitionManager with 3-second debounce logic
  const transitionManagerRef = useRef<PaceTransitionManager | null>(null);
  if (!transitionManagerRef.current) {
    transitionManagerRef.current = new PaceTransitionManager(
      speed,
      previousSpeed,
      3000,
      (current, prev) => {
        setSpeed(current);
        setPreviousSpeed(prev);
        localStorage.setItem('pacecast-speed', current.toFixed(1));
        localStorage.setItem('pacecast-previous-speed', prev.toFixed(1));
      }
    );
  }

  // Hold / long-press timers for +/- buttons
  const holdTimeout = useRef<number | null>(null);
  const holdInterval = useRef<number | null>(null);

  useEffect(() => {
    localStorage.setItem('pacecast-speed', speed.toFixed(1));
  }, [speed]);

  useEffect(() => {
    localStorage.setItem('pacecast-previous-speed', previousSpeed.toFixed(1));
  }, [previousSpeed]);

  useEffect(() => {
    return () => stopHold();
  }, []);

  function stopHold() {
    if (holdTimeout.current !== null) {
      window.clearTimeout(holdTimeout.current);
      holdTimeout.current = null;
    }
    if (holdInterval.current !== null) {
      window.clearInterval(holdInterval.current);
      holdInterval.current = null;
    }
  }

  function startHold(direction: -1 | 1) {
    stopHold();
    setKeypadValue('');
    const activeUnit = unitSystemRef.current;
    const res = transitionManagerRef.current?.adjustBy(direction * 0.1, activeUnit);
    if (res) {
      setSpeed(res.current);
      setPreviousSpeed(res.previous);
    }

    holdTimeout.current = window.setTimeout(() => {
      const resTick = transitionManagerRef.current?.adjustBy(
        direction * 0.5,
        unitSystemRef.current
      );
      if (resTick) {
        setSpeed(resTick.current);
        setPreviousSpeed(resTick.previous);
      }

      holdInterval.current = window.setInterval(() => {
        const resInterval = transitionManagerRef.current?.adjustBy(
          direction * 0.5,
          unitSystemRef.current
        );
        if (resInterval) {
          setSpeed(resInterval.current);
          setPreviousSpeed(resInterval.previous);
        }
      }, HOLD_REPEAT);
    }, HOLD_DELAY);
  }

  function pressKey(key: string) {
    if (key === 'backspace') {
      setKeypadValue((val) => val.slice(0, -1));
      return;
    }

    const maxSpeedInUnit =
      unitSystemRef.current === 'metric'
        ? MAX_SPEED_KMH
        : roundToTenth(kmhToMph(MAX_SPEED_KMH));

    setKeypadValue((current) => {
      if (key === '.' && current.includes('.')) return current;
      if (current.includes('.') && current.split('.')[1].length >= 1) return current;
      const next = current === '0' && key !== '.' ? key : current + key;
      const numeric = Number(next);
      if (Number.isFinite(numeric) && numeric > maxSpeedInUnit) return current;
      return next.slice(0, 4);
    });
  }

  function applyKeypad() {
    const parsed = Number(keypadValue);
    if (!Number.isFinite(parsed) || keypadValue === '') return;
    const targetSpeedKmh =
      unitSystemRef.current === 'metric' ? parsed : mphToKmh(parsed);
    const res = transitionManagerRef.current?.submitExact(targetSpeedKmh);
    if (res) {
      setSpeed(res.current);
      setPreviousSpeed(res.previous);
    }
    setKeypadValue('');
  }

  function recallPrevious() {
    const res = transitionManagerRef.current?.swapPaces();
    if (res) {
      setSpeed(res.current);
      setPreviousSpeed(res.previous);
    }
    setKeypadValue('');
  }

  function choosePreset(presetSpeed: number) {
    const res = transitionManagerRef.current?.submitExact(presetSpeed);
    if (res) {
      setSpeed(res.current);
      setPreviousSpeed(res.previous);
    }
    setKeypadValue('');
  }

  return (
    <div className="w-full max-w-xl mx-auto h-full flex flex-col justify-between overflow-hidden gap-1.5 sm:gap-2">
      {/* Top Header */}
      <header
        style={{ paddingRight: '6px', paddingLeft: '6px' }}
        className="shrink-0 flex items-center justify-between gap-1 pb-0.5 pt-0.5 px-0.5"
      >
        <div className="flex items-baseline gap-1.5 sm:gap-2.5 min-w-0 select-none">
          <h1 className="text-[22px] sm:text-[28px] font-black tracking-tight text-white leading-tight truncate">
            PaceCast
          </h1>
          <span
            className="text-sm sm:text-xl font-bold font-mono text-neutral-300 tracking-tight shrink-0"
            aria-label={`Current time ${currentTime}`}
          >
            {currentTime}
          </span>
        </div>

        <div className="flex items-center gap-1 sm:gap-1.5 shrink-0">
          {/* Interactive Status Pill */}
          <button
            onClick={onToggleBroadcasting}
            className={`flex items-center gap-1 sm:gap-1.5 px-2 sm:px-2.5 py-0.5 sm:py-1 rounded-full border transition select-none cursor-pointer ${
              isBroadcasting
                ? 'bg-emerald-500/15 border-emerald-500/50 text-emerald-400 shadow-[0_0_12px_rgba(74,222,128,0.2)]'
                : 'bg-[#222527] border-[#2e3235] text-neutral-400 hover:text-white'
            }`}
            title="Click to toggle BLE Advertising"
          >
            <span
              className={`w-2 h-2 rounded-full shrink-0 ${
                isBroadcasting ? 'bg-[#4ade80] animate-pulse-dot' : 'bg-neutral-500'
              }`}
            />
            <span className="text-[11px] sm:text-[13px] font-bold tracking-wide">
              {isBroadcasting ? 'Broadcasting' : 'Standby'}
            </span>
          </button>

          {/* Battery Percentage Indicator in #4ade80 */}
          <span
            style={{ color: '#4ade80' }}
            className="text-xs sm:text-sm font-bold font-mono tracking-tight pl-0.5 shrink-0"
            aria-label={`Battery ${batteryLevel}%`}
          >
            {batteryLevel}%
          </span>
        </div>
      </header>

      {/* Dynamic Island Live Overlay Preview (flanking either side of top front-facing camera island when minimised while broadcasting) */}
      {dynamicIslandPreview && isBroadcasting && (
        <aside
          onClick={() => setDynamicIslandPreview(false)}
          title="Dynamic Island Overlay (click to open app back up)"
          aria-label="Dynamic Island live broadcast speed overlay"
          className="fixed top-1.5 left-1/2 -translate-x-1/2 z-50 flex flex-col items-center select-none animate-fade-in"
        >
          <div className="flex items-center bg-black rounded-full px-2 py-1 shadow-[0_4px_20px_rgba(0,0,0,0.85)] cursor-pointer">
            {/* Left side of front camera island: Speed (no dot) */}
            <div className="flex items-baseline whitespace-nowrap font-mono">
              <span className="text-xs sm:text-[13.5px] font-black text-[#4ade80] tracking-tight">
                {unitSystem === 'metric' ? speed.toFixed(1) : kmhToMph(speed).toFixed(1)}
              </span>
              <span className="text-[10px] font-bold text-neutral-300 ml-0.5">
                {unitSystem === 'metric' ? 'km/h' : 'mph'}
              </span>
            </div>

            {/* Center front-facing camera island cutout */}
            <div className="w-8 flex items-center justify-center shrink-0">
              <span className="w-4 h-4 rounded-full bg-black border border-neutral-800 shadow-inner flex items-center justify-center">
                <span className="w-1.5 h-1.5 rounded-full bg-[#16202a]" />
              </span>
            </div>

            {/* Right side of front camera island: Live Pace */}
            <div className="flex items-baseline whitespace-nowrap font-mono">
              <span className="text-xs sm:text-[13.5px] font-black text-white tracking-tight">
                {unitSystem === 'metric' ? formatPace(speed) : formatPaceMile(speed)}
              </span>
              <span className="text-[10px] font-bold text-neutral-300 ml-0.5">
                {unitSystem === 'metric' ? '/km' : '/mi'}
              </span>
            </div>
          </div>
        </aside>
      )}

      {/* Current Pace & Speed Card (shrink-0, compacted height) */}
      <section
        className="shrink-0 bg-[#222527] border border-[#2e3235] rounded-2xl overflow-hidden shadow-inner flex flex-col"
        aria-label="Current pace and speed controller"
      >
        <button
          type="button"
          onClick={toggleUnitSystem}
          className="w-full text-left pt-1.5 pb-1 px-2.5 sm:px-4 hover:bg-white/[0.03] transition group cursor-pointer select-none"
          title={`Tap to switch to ${unitSystem === 'metric' ? 'mph & /mi' : 'km/h & /km'}`}
          aria-label={`Current speed and pace. Tap to toggle unit system, currently ${unitSystem === 'metric' ? 'km/h' : 'mph'}`}
        >
          <div className="grid grid-cols-2 gap-3 items-center">
            {/* Speed readout */}
            <div className="text-center border-r border-[#2e3235] pr-1.5 sm:pr-2">
              <div className="flex items-baseline justify-center gap-1 font-mono">
                <span className="text-[52px] sm:text-[66px] font-black text-white tracking-tighter leading-none">
                  {unitSystem === 'metric' ? speed.toFixed(1) : kmhToMph(speed).toFixed(1)}
                </span>
                <span className="text-sm sm:text-base font-semibold text-neutral-400 shrink-0">
                  {unitSystem === 'metric' ? 'km/h' : 'mph'}
                </span>
              </div>
            </div>

            {/* Pace readout (/km or /mi) */}
            <div className="text-center pl-1.5 sm:pl-2">
              <div className="flex items-baseline justify-center gap-1 font-mono">
                <span className="text-[52px] sm:text-[66px] font-black text-[#4ade80] tracking-tighter leading-none">
                  {unitSystem === 'metric' ? formatPace(speed) : formatPaceMile(speed)}
                </span>
                <span className="text-sm sm:text-base font-semibold text-neutral-400 shrink-0">
                  {unitSystem === 'metric' ? '/km' : '/mi'}
                </span>
              </div>
            </div>
          </div>

          {/* Inline Labels: SPEED on left, Tap to switch hint in middle, PACE on right */}
          <div className="flex items-center justify-between px-2 sm:px-4 mt-0.5 text-xs font-bold">
            <span className="text-neutral-400 uppercase tracking-wider">
              Speed
            </span>
            <span className="text-[10px] text-neutral-400 group-hover:text-emerald-400 transition font-normal whitespace-nowrap">
              Tap to switch to {unitSystem === 'metric' ? 'mph · /Mi' : 'km/h · /km'}
            </span>
            <span className="text-neutral-400 uppercase tracking-wider">
              Pace
            </span>
          </div>
        </button>

        {/* Adjuster Buttons: ZERO padding under, left of '-', and right of '+' */}
        <div className="flex items-stretch justify-between w-full pt-1 pb-0 pl-0 pr-0">
          <button
            className="btn-3d-neutral flex-1 h-[58px] rounded-none rounded-bl-2xl flex items-center justify-center text-[46px] leading-none font-bold cursor-pointer disabled:opacity-40 disabled:pointer-events-none"
            aria-label="Decrease speed"
            onPointerDown={() => startHold(-1)}
            onPointerUp={stopHold}
            onPointerCancel={stopHold}
            onPointerLeave={stopHold}
            onContextMenu={(e) => e.preventDefault()}
            disabled={speed <= MIN_SPEED_KMH}
          >
            −
          </button>

          <div className="flex flex-col items-center justify-center px-2 sm:px-3 select-none">
            <span className="text-lg font-black text-white leading-tight">± 0.1</span>
            <span className="text-xs text-neutral-400 whitespace-nowrap">Hold for 0.5</span>
          </div>

          <button
            className="btn-3d-mint flex-1 h-[58px] rounded-none rounded-br-2xl flex items-center justify-center text-[46px] leading-none font-black cursor-pointer disabled:opacity-40 disabled:pointer-events-none"
            aria-label="Increase speed"
            onPointerDown={() => startHold(1)}
            onPointerUp={stopHold}
            onPointerCancel={stopHold}
            onPointerLeave={stopHold}
            onContextMenu={(e) => e.preventDefault()}
            disabled={speed >= MAX_SPEED_KMH}
          >
            +
          </button>
        </div>
      </section>

      {/* Quick Speed Presets Header */}
      <div
        style={{ marginBottom: '-2px', marginTop: '-6px' }}
        className="shrink-0 flex items-center justify-between text-sm font-bold text-neutral-400 uppercase tracking-wider px-1"
      >
        <span
          id="presets-heading"
          style={{ fontWeight: 'bold', fontSize: '14px', color: '#b6b6b6' }}
          className="flex items-center gap-1.5"
        >
          <Layers className="w-4 h-4 text-emerald-400" />
          Presets
        </span>
        <span
          style={{ height: '20px', fontSize: '13px', fontWeight: 'bold', color: '#b6b6b6' }}
          className="text-xs text-neutral-400 font-normal"
        >
          Press and hold to change
        </span>
      </div>

      {/* Proportional Bottom Control Grid: Presets (max 52px) + Switch/Buffer (max 76px) + Enter Pace & Keypad shrink together on compact screens */}
      <div className="flex-1 min-h-0 flex flex-col gap-1.5 sm:gap-2 pb-0.5">
        {/* Quick Speed Presets Row (shrinks proportionally with keypad, capped at 52px max height) */}
        <section
          className="flex-[0.68] min-h-0 max-h-[52px] grid grid-cols-6 gap-1.5"
          aria-labelledby="presets-heading"
        >
          {presets.map((p, index) => {
            const isSelected =
              unitSystem === 'metric'
                ? Math.abs(speed - p) < 0.05
                : Math.abs(
                    roundToTenth(kmhToMph(speed)) - getDisplayPresetSpeed(p, 'imperial')
                  ) < 0.05;
            const presetLabel = formatPresetSpeed(p, unitSystem);
            const unitLabel = unitSystem === 'metric' ? 'km/h' : 'mph';
            return (
              <button
                key={index}
                onPointerDown={() => handlePresetPointerDown(index)}
                onPointerUp={() => handlePresetPointerUp(index)}
                onPointerCancel={handlePresetPointerCancel}
                onPointerLeave={handlePresetPointerCancel}
                onContextMenu={(e) => e.preventDefault()}
                className={`[container-type:size] h-full w-full rounded-lg font-mono tracking-tighter font-bold border transition cursor-pointer flex items-center justify-center select-none overflow-hidden active:scale-[0.98] ${
                  isSelected
                    ? 'bg-emerald-500 text-black border-emerald-400 shadow-[0_0_8px_rgba(74,222,128,0.3)]'
                    : 'bg-[#222527] text-neutral-300 border-[#2e3235] hover:border-neutral-500 hover:text-white'
                }`}
                aria-label={`Preset ${index + 1}: ${presetLabel} ${unitLabel}. Press and hold 1s to change.`}
              >
                <span className="text-[clamp(14px,min(56cqh,40cqw),28px)] leading-none whitespace-nowrap">
                  {presetLabel}
                </span>
              </button>
            );
          })}
        </section>

        {/* Switch Card & Keypad Display Row (shrinks proportionally with keypad, capped at 76px max height) */}
        <div className="flex-1 min-h-0 max-h-[76px] grid grid-cols-2 gap-2 sm:gap-3">
          {/* Switch Button with container-query responsive typography */}
          <button
            onClick={recallPrevious}
            className="[container-type:size] h-full w-full flex items-center justify-between gap-1 px-2 sm:px-3.5 rounded-xl bg-[#222527] border border-[#2e3235] hover:border-emerald-500/40 transition group cursor-pointer text-left overflow-hidden"
            title="Tap to switch with Current Pace (Interval Mode)"
            aria-label={`Switch with previous pace of ${unitSystem === 'metric' ? previousSpeed.toFixed(1) + ' km/h' : kmhToMph(previousSpeed).toFixed(1) + ' mph'}`}
          >
            <div className="flex items-baseline font-mono min-w-0">
              <span className="text-[clamp(20px,min(74cqh,25cqw),62px)] leading-none font-black tracking-tighter text-white group-hover:text-emerald-400 transition whitespace-nowrap">
                {unitSystem === 'metric' ? previousSpeed.toFixed(1) : kmhToMph(previousSpeed).toFixed(1)}
              </span>
            </div>
            <div className="flex flex-col items-end justify-center gap-0.5 shrink-0 leading-none">
              <div className="flex items-center gap-1">
                <span className="text-[clamp(9px,18cqh,13px)] font-bold text-neutral-300 uppercase tracking-tight select-none">
                  Switch
                </span>
                <RotateCcw className="w-[clamp(11px,22cqh,16px)] h-[clamp(11px,22cqh,16px)] text-emerald-400 group-hover:rotate-180 transition duration-300 shrink-0" />
              </div>
              <span className="text-[clamp(10px,20cqh,14px)] font-semibold font-mono text-neutral-400">
                {unitSystem === 'metric' ? 'km/h' : 'mph'}
              </span>
            </div>
          </button>

          {/* Keypad Display Box (light blue #a3d6d6 with black font when typing before Enter is pressed; #545454 otherwise) */}
          <div
            style={{
              backgroundColor: keypadValue !== '' ? '#a3d6d6' : '#545454',
              fontWeight: 'bold',
              color: keypadValue !== '' ? '#000000' : '#d4d4d4',
            }}
            className="[container-type:size] h-full w-full flex items-center justify-between gap-1 px-2.5 sm:px-3.5 rounded-xl border border-[#2e3235] text-right font-mono shadow-inner transition-colors overflow-hidden"
          >
            <div className="flex flex-col items-start justify-center gap-0.5 shrink-0 leading-none text-left">
              <span
                className={`text-[clamp(9px,18cqh,13px)] font-bold uppercase tracking-tight font-sans ${
                  keypadValue !== '' ? 'text-black' : 'text-neutral-300'
                }`}
              >
                Buffer
              </span>
              <span
                className={`text-[clamp(10px,20cqh,14px)] font-bold ${
                  keypadValue !== '' ? 'text-black' : 'text-neutral-300'
                }`}
              >
                {unitSystem === 'metric' ? 'km/h' : 'mph'}
              </span>
            </div>
            <div className="flex items-center justify-end min-w-0">
              <span
                className={`text-[clamp(22px,min(78cqh,27cqw),66px)] leading-none font-black tracking-tighter whitespace-nowrap ${
                  keypadValue !== '' ? 'text-black' : 'text-neutral-300'
                }`}
              >
                {keypadValue || '—'}
              </span>
            </div>
          </div>
        </div>

        {/* Exact Pace Numpad (Enter Pace + 4 rows of digits, sharing remaining 5/6 height proportionally) */}
        <section className="flex-[5] min-h-0 flex flex-col gap-1.5 sm:gap-2" aria-label="Exact pace numpad">
          <div className="flex-1 min-h-0 flex">
            <button
              onClick={applyKeypad}
              disabled={keypadValue === ''}
              className={`[container-type:size] w-full h-full rounded-xl font-bold flex items-center justify-center gap-2 uppercase tracking-wider transition cursor-pointer border ${
                keypadValue !== ''
                  ? 'bg-[#4ade80] text-[#052e16] border-[#16a34a] border-b-4 hover:brightness-105 active:translate-y-1 active:border-b-0'
                  : 'bg-[#222527] text-neutral-500 border-[#2e3235] cursor-not-allowed opacity-60'
              }`}
              aria-label="Enter typed pace"
            >
              <span className="text-[clamp(16px,50cqh,32px)] leading-none">Enter pace</span>
              <CornerDownLeft className="w-[clamp(18px,50cqh,32px)] h-[clamp(18px,50cqh,32px)] shrink-0" />
            </button>
          </div>

          <div className="flex-[4] min-h-0 grid grid-cols-3 grid-rows-4 gap-1.5 sm:gap-2">
            {['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0'].map((digit) => (
              <button
                key={digit}
                onClick={() => pressKey(digit)}
                className="[container-type:size] btn-3d-keypad h-full w-full rounded-xl font-bold font-mono cursor-pointer flex items-center justify-center active:scale-[0.99]"
                aria-label={`Keypad digit ${digit}`}
              >
                <span className="text-[clamp(20px,64cqh,56px)] leading-none">{digit}</span>
              </button>
            ))}

            <button
              onClick={() => pressKey('backspace')}
              className="[container-type:size] btn-3d-keypad h-full w-full rounded-xl flex items-center justify-center text-neutral-300 hover:text-red-400 cursor-pointer active:scale-[0.99]"
              aria-label="Delete last digit"
            >
              <Delete className="w-[clamp(20px,54cqh,42px)] h-[clamp(20px,54cqh,42px)]" />
            </button>
          </div>
        </section>
      </div>

      {/* Android System Gesture Navigation Bar (WindowInsets.Type.navigationBars() — swipe up to minimize / go home, swipe up & hold for Recent apps, swipe left/right to switch apps) */}
      <footer
        className="shrink-0 flex items-center justify-center pt-1 pb-0.5 select-none"
        aria-label="Android gesture navigation bar"
      >
        <button
          type="button"
          onClick={() => setDynamicIslandPreview((prev) => !prev)}
          title="Android Gesture Navigation Bar (WindowInsets.Type.navigationBars()): Swipe up to minimize & show Dynamic Island · Swipe up & hold for Overview · Swipe left/right to switch apps"
          aria-label="Gesture navigation handle — tap or swipe up to toggle minimized Dynamic Island view"
          className="group py-1 px-6 flex items-center justify-center cursor-pointer"
        >
          <span
            className={`w-32 h-1 rounded-full transition-colors ${
              dynamicIslandPreview && isBroadcasting
                ? 'bg-emerald-400/80'
                : 'bg-neutral-500/80 group-hover:bg-neutral-300'
            }`}
          />
        </button>
      </footer>

      {/* Preset Editor Modal */}
      {editingPresetIndex !== null && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-fade-in">
          <div className="w-full max-w-sm bg-[#181a1b] border border-[#2e3235] rounded-2xl shadow-2xl overflow-hidden p-5 space-y-4">
            <div className="flex items-center justify-between pb-2 border-b border-[#2e3235]">
              <div>
                <h3 className="text-lg font-bold text-white">
                  Edit Preset #{editingPresetIndex + 1}
                </h3>
                <p className="text-xs text-neutral-400">
                  {unitSystem === 'metric'
                    ? 'Enter speed 0.0 – 24.0 km/h (0.1 increments)'
                    : 'Enter speed 0.0 – 14.9 mph (0.1 increments)'}
                </p>
              </div>
              <button
                onClick={closeEditPreset}
                className="p-1 rounded-lg text-neutral-400 hover:text-white hover:bg-neutral-800 transition"
                aria-label="Close preset editor"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="p-3 rounded-xl bg-[#222527] border border-[#2e3235] flex items-center justify-between">
              <span className="text-xs font-bold text-neutral-400 uppercase tracking-wider">
                Target Speed
              </span>
              <div className="flex items-baseline gap-1 font-mono">
                <span className="text-3xl font-black text-[#4ade80]">
                  {presetEditBuffer || '—'}
                </span>
                <span className="text-sm font-semibold text-neutral-400">
                  {unitSystem === 'metric' ? 'km/h' : 'mph'}
                </span>
              </div>
            </div>

            <div className="grid grid-cols-4 gap-1.5">
              {[-0.5, -0.1, 0.1, 0.5].map((delta) => (
                <button
                  key={delta}
                  onClick={() => handlePresetNudge(delta)}
                  className="py-1.5 rounded-lg bg-[#222527] border border-[#2e3235] text-xs font-mono font-bold text-white hover:border-emerald-500/50 hover:text-emerald-400 transition"
                >
                  {delta > 0 ? `+${delta}` : delta}
                </button>
              ))}
            </div>

            <div className="grid grid-cols-3 gap-2">
              {['1', '2', '3', '4', '5', '6', '7', '8', '9', '.', '0'].map((digit) => (
                <button
                  key={digit}
                  onClick={() => handlePresetKeypadPress(digit)}
                  className="h-11 rounded-xl bg-[#222527] border border-[#2e3235] text-lg font-bold font-mono text-white hover:border-neutral-500 transition active:scale-95"
                >
                  {digit}
                </button>
              ))}
              <button
                onClick={() => handlePresetKeypadPress('backspace')}
                className="h-11 rounded-xl bg-[#222527] border border-[#2e3235] flex items-center justify-center text-neutral-300 hover:text-red-400 transition active:scale-95"
                aria-label="Delete digit"
              >
                <Delete className="w-5 h-5" />
              </button>
            </div>

            <div className="flex gap-2 pt-2">
              <button
                onClick={closeEditPreset}
                className="flex-1 py-2.5 rounded-xl border border-[#2e3235] text-sm font-bold text-neutral-300 hover:text-white hover:bg-neutral-800 transition"
              >
                Cancel
              </button>
              <button
                onClick={saveEditedPreset}
                disabled={presetEditBuffer === ''}
                className="flex-1 py-2.5 rounded-xl bg-emerald-500 hover:bg-emerald-400 text-black text-sm font-bold transition flex items-center justify-center gap-1.5 disabled:opacity-40"
              >
                <Check className="w-4 h-4" />
                <span>Save</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
