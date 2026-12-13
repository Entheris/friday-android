(() => {
  "use strict";

  const STORAGE_KEY = "friday_ios_pwa_state_v1";
  const DEFAULT_GEMINI_MODEL = "gemini-flash-latest";
  const LEGACY_RETIRED_GEMINI_MODELS = new Set([
    "gemini-2.5-flash",
    "models/gemini-2.5-flash",
    "gemini-1.5-flash",
    "gemini-1.5-pro",
    "gemini-1.0-pro",
  ]);
  const PRESET_GEMINI_MODELS = [
    "gemini-flash-latest",
    "gemini-3.5-flash-lite",
    "gemini-3.5-flash",
    "gemini-3.8-flash",
    "gemini-3.1-flash-lite",
    "gemini-3-flash-preview",
    "gemini-2.5-flash-lite",
    "gemini-2.0-flash",
  ];
  const EXCLUDED_GEMINI_TOKENS = [
    "embedding", "imagen", "veo", "aqa", "tts", "-image", "image-", "-live",
    "computer-use", "robotics", "gemma", "learnlm", "vision", "audio",
    "translate", "gemini-1.0", "gemini-1.5", "pro-vision", "deep-research",
    "exp-03", "exp-08",
  ];

  const DEFAULT_ELEVEN_VOICES = [
    { id: "Xb7hH8MSUJpSbSDYk0k2", label: "Alice · British · Confident" },
    { id: "EXAVITQu4vr4xnSDxMaL", label: "Sarah · Warm · Natural" },
    { id: "JBFqnCBsd6RMkjVDRZzb", label: "George · British · Warm" },
    { id: "CwhRBWXzGAHq8TQ4Fs17", label: "Roger · Composed · Clear" },
  ];

  const THEME_COLORS = {
    cyberViolet: { primary: "#A78BFA", secondary: "#38BDF8" },
    arcCyan: { primary: "#22D3EE", secondary: "#60A5FA" },
    liquidTitanium: { primary: "#D9E2EC", secondary: "#93C5FD" },
    crimsonTech: { primary: "#FB7185", secondary: "#FBBF24" },
    emeraldMatrix: { primary: "#34D399", secondary: "#22D3EE" },
    cyberPink: { primary: "#F472B6", secondary: "#E879F9" },
  };

  function defaultState() {
    const sid = "session_" + Date.now();
    return {
      settings: {
        nickname: "boss",
        defaultCity: "Bacolod City",
        useDeviceLocation: true,
        theme: "cyberViolet",
        provider: "gemini",
        geminiModel: DEFAULT_GEMINI_MODEL,
        geminiKey: "",
        openAiUrl: "https://api.openai.com/v1",
        openAiModel: "gpt-4o-mini",
        openAiKey: "",
        autoSpeak: true,
        wakeWord: false,
        speechLocale: "en-PH",
        voiceEngine: "elevenlabs",
        elevenKey: "",
        elevenVoiceId: "Xb7hH8MSUJpSbSDYk0k2",
        spotifyClientId: "",
        spotifyAccessToken: "",
        spotifyRefreshToken: "",
        spotifyExpiresAt: 0,
      },
      activeSessionId: sid,
      sessions: [{ id: sid, title: "New Conversation", updatedAt: Date.now(), count: 0 }],
      messagesBySession: { [sid]: [] },
      notes: [],
      memory: [],
      elevenVoices: DEFAULT_ELEVEN_VOICES,
      geminiModels: PRESET_GEMINI_MODELS.slice(),
      installDismissed: false,
    };
  }

  function loadState() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaultState();
      const parsed = JSON.parse(raw);
      const base = defaultState();
      const merged = {
        ...base,
        ...parsed,
        settings: { ...base.settings, ...(parsed.settings || {}) },
      };
      // Seamlessly auto-upgrade retired gemini-2.5-flash / legacy models on load
      const savedModel = (merged.settings.geminiModel || "").trim();
      if (!savedModel || LEGACY_RETIRED_GEMINI_MODELS.has(savedModel.toLowerCase())) {
        merged.settings.geminiModel = DEFAULT_GEMINI_MODEL;
      } else {
        merged.settings.geminiModel = savedModel.replace(/^models\//i, "");
      }
      if (!Array.isArray(merged.geminiModels) || !merged.geminiModels.length) {
        merged.geminiModels = PRESET_GEMINI_MODELS.slice();
      }
      if (!merged.sessions || !merged.sessions.length) {
        merged.sessions = base.sessions;
        merged.activeSessionId = base.activeSessionId;
        merged.messagesBySession = base.messagesBySession;
      }
      return merged;
    } catch {
      return defaultState();
    }
  }

  let state = loadState();
  let assistantState = "idle"; // idle | listening | thinking | speaking | error
  let statusLine = "Tap core to speak";
  let liveWeather = null;
  let activeAudio = null;
  let recognition = null;
  let wakeRecognition = null;
  let silenceTimer = null;
  let latestTranscript = "";
  let liveAmplitude = 0;
  let spotifyLastDiag = "";
  let pendingSpotifyAutoplay = null; // { id, title, artist, ts }
  let cachedLiveGeminiModels = [];
  const modelsRejectingThinkingConfig = new Set();
  let geminiModelLastDiag = "";

  function saveState() {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(state));
    } catch {
      // Ignore quota errors
    }
  }

  // ---------- DOM refs ----------
  const $ = (id) => document.getElementById(id);
  const heroStage = $("heroStage");
  const chatStage = $("chatStage");
  const messagesList = $("messagesList");
  const promptInput = $("promptInput");
  const micIcon = $("micIcon");
  const sendIcon = $("sendIcon");
  const listeningDock = $("listeningDock");
  const composerBar = $("composerBar");
  const liveTranscriptEl = $("liveTranscript");
  const stopSpeakBtn = $("stopSpeakBtn");

  // ---------- Safe Math Evaluator (Zero eval) ----------
  function evaluateMath(expr) {
    const src = expr.replace(/\s+/g, "");
    if (!src) throw new Error("Empty expression");
    let pos = 0;
    function parseExpr() {
      let v = parseTerm();
      while (pos < src.length && (src[pos] === "+" || src[pos] === "-")) {
        const op = src[pos++];
        const r = parseTerm();
        v = op === "+" ? v + r : v - r;
      }
      return v;
    }
    function parseTerm() {
      let v = parseFactor();
      while (pos < src.length && (src[pos] === "*" || src[pos] === "/")) {
        const op = src[pos++];
        const r = parseFactor();
        if (op === "/") {
          if (Math.abs(r) < 1e-12) throw new Error("Cannot divide by zero");
          v /= r;
        } else {
          v *= r;
        }
      }
      return v;
    }
    function parseFactor() {
      if (src[pos] === "+" || src[pos] === "-") {
        const sign = src[pos++] === "-" ? -1 : 1;
        return sign * parseFactor();
      }
      if (src[pos] === "(") {
        pos++;
        const v = parseExpr();
        if (src[pos] !== ")") throw new Error("Missing closing parenthesis");
        pos++;
        return v;
      }
      const start = pos;
      let dot = false;
      while (pos < src.length && (/\d/.test(src[pos]) || (src[pos] === "." && !dot))) {
        if (src[pos] === ".") dot = true;
        pos++;
      }
      const num = Number(src.slice(start, pos));
      if (pos === start || !Number.isFinite(num)) throw new Error("Invalid number");
      return num;
    }
    const res = parseExpr();
    if (pos !== src.length) throw new Error("Unexpected token");
    return res;
  }

  // ---------- Relative Date Resolver ----------
  function resolveRelativeDate(text) {
    const lower = text.toLowerCase();
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    let target = null;

    if (lower.includes("day after tomorrow")) {
      target = new Date(today.getTime() + 2 * 86400000);
    } else if (lower.includes("tomorrow")) {
      target = new Date(today.getTime() + 86400000);
    } else if (lower.includes("today") || lower.includes("tonight")) {
      target = today;
    } else {
      const inDays = lower.match(/\bin\s+(\d{1,2})\s+days?\b/);
      if (inDays) {
        target = new Date(today.getTime() + Number(inDays[1]) * 86400000);
      } else {
        const days = ["sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"];
        for (let i = 0; i < days.length; i++) {
          if (new RegExp(`\\b${days[i]}\\b`).test(lower)) {
            let delta = (i - today.getDay() + 7) % 7;
            if (delta === 0) delta = 7;
            target = new Date(today.getTime() + delta * 86400000);
            break;
          }
        }
      }
    }
    if (!target) return null;
    const label = target.toLocaleDateString("en-US", {
      weekday: "long",
      month: "short",
      day: "numeric",
      year: "numeric",
    });
    return { iso: target.toISOString().slice(0, 10), label };
  }

  // ---------- Wake Word Matcher ----------
  function extractWakeCommand(transcript) {
    const clean = (transcript || "").trim();
    if (!clean) return { matched: false, command: "" };
    const re = /\b(?:(?:hey|ok|okay|hi|yo|hello)\s+(?:friday|fry\s*day|fridays|frida|friendly|fried|freddy)|(?:friday|fry\s*day|fridays))\b[\s,.:;!\-]*/i;
    const m = clean.match(re);
    if (!m) return { matched: false, command: "" };
    let after = clean.slice(m.index + m[0].length).trim();
    for (let i = 0; i < 4; i++) {
      const lead = after.match(new RegExp("^" + re.source, "i"));
      if (!lead) break;
      after = after.slice(lead[0].length).trim();
    }
    if (/^(?:hey|hi|hello|yo|ok|okay|um|uh|please)[\s,.:;!\-]*$/i.test(after)) after = "";
    return { matched: true, command: after };
  }

  // ---------- 0ms Deterministic Local Intent Parser ----------
  const NON_MUSIC = new Set([
    "valorant", "dota", "dota 2", "league", "cs2", "minecraft", "roblox",
    "chess", "poker", "piano", "guitar", "games", "game", "it", "this", "that",
  ]);

  function parseLocalIntent(input) {
    let raw = input.trim().replace(/^(?:hey\s+|ok\s+|okay\s+|hi\s+)?friday\s*[,:;\-!\s]+/i, "").trim();
    for (let i = 0; i < 3; i++) {
      const next = raw.replace(/^(?:(?:can|could|would|will)\s+you\s+|please\s+|kindly\s+|go\s+ahead\s+and\s+)/i, "").trim();
      if (next === raw) break;
      raw = next;
    }
    if (!raw) return null;
    const lower = raw.toLowerCase();
    const noPunct = lower.replace(/[.?!,\s]+$/g, "");

    const memSave = raw.match(/^remember\s+(?:that\s+)?(.+)$/i);
    if (memSave) {
      const parts = memSave[1].split(" is ");
      const key = parts.length >= 2 ? parts[0].trim() : "fact_" + (Date.now() % 10000);
      const val = parts.length >= 2 ? parts.slice(1).join(" is ").trim() : memSave[1].trim();
      return { tool: "save_memory", args: { key, value: val } };
    }
    if (["what do you remember", "show memory", "list memory", "my memory"].includes(noPunct)) {
      return { tool: "search_memory", args: { query: "" } };
    }

    const noteAdd = raw.match(/^(?:add\s+a?\s*note|take\s+a?\s*note|note\s+down|remind\s+me\s+to)\s*[,:;\-\.]*\s*(.+)$/i);
    if (noteAdd && noteAdd[1].trim()) {
      return { tool: "add_note", args: { title: noteAdd[1].replace(/[.;\s]+$/, "").trim() } };
    }
    if (["list notes", "show my notes", "my notes", "read my notes"].includes(noPunct)) {
      return { tool: "list_notes", args: {} };
    }

    const calc = lower.match(/^(?:calculate|compute|what\s+is|eval)\s+([0-9+\-*/().\s]+)\??$/);
    if (calc && /[+\-*/]/.test(calc[1])) {
      return { tool: "calculate", args: { expression: calc[1].trim() } };
    }

    if (["what time is it", "what's the time", "whats the time", "time", "date", "what date is it"].includes(noPunct)) {
      return { tool: "clock", args: {} };
    }

    const playAppFirst = raw.match(/^(spotify|apple\s+music|youtube\s+music)\s*[,:;\-\s]+(?:play|put\s+on|queue)\s+(?:me\s+)?(?:the\s+song\s+|song\s+)?(.+?)[\s.!?]*$/i);
    if (playAppFirst && cleanMusicTail(playAppFirst[2])) {
      return { tool: "play_music", args: { query: cleanMusicTail(playAppFirst[2]), app: playAppFirst[1] } };
    }
    const playOn = raw.match(/^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:the\s+song\s+|a\s+song\s+|song\s+|the\s+track\s+|track\s+|music\s+)?(.+?)\s+(?:on|in|using)\s+(spotify|apple\s+music|youtube\s+music|music)(?:\s+(?:please|now|for\s+me|po))*[\s.!?]*$/i);
    if (playOn) {
      return { tool: "play_music", args: { query: cleanMusicTail(playOn[1]), app: playOn[2] } };
    }
    const playSong = raw.match(/^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:(?:the\s+song|a\s+song|song|the\s+track|track|music)\s+([\p{L}\p{N}\s'",&.\-\u2018\u2019\u201C\u201D]+)|([\p{L}\p{N}\s'",&.\-\u2018\u2019\u201C\u201D]{2,48}\s+by\s+[\p{L}\p{N}\s'",&.\-\u2018\u2019\u201C\u201D]{2,40}))[\s.!?]*$/iu);
    if (playSong) {
      return { tool: "play_music", args: { query: cleanMusicTail(playSong[1] || playSong[2]) } };
    }
    const playDirect = raw.match(/^(?:play|put\s+on)\s+(?:me\s+)?([\p{L}\p{N}][\p{L}\p{N}\s'",&.\-\u2018\u2019\u201C\u201D]{1,50})[\s.!?]*$/iu);
    if (playDirect) {
      const q = cleanMusicTail(playDirect[1]);
      const ql = q.toLowerCase();
      if (q && ql.split(/\s+/).length <= 7 && !NON_MUSIC.has(ql) && !ql.startsWith("a game") && !ql.includes("video")) {
        return { tool: "play_music", args: { query: q } };
      }
    }

    const weatherM = raw.match(/^(?:what(?:'s| is)\s+the\s+)?weather(?:\s+(?:in|for|at)\s+([A-Za-z\s,\-]{2,48}))?\??$/i);
    if (weatherM) {
      const city = (weatherM[1] || "").replace(/(?:\s+(?:right\s+now|currently|today|tonight|tomorrow|now|please|po))+\s*$/i, "").trim();
      return { tool: "get_weather", args: { city } };
    }

    if (/\bvalorant\b/i.test(raw) && /\b(live|score|scores|match|matches|today|now|patch|upcoming|result|results|vct|prx|loud|envy|sen|fnatic)\b/i.test(raw)) {
      const team = raw.replace(/\b(what|whats|what's|are|is|the|live|valorant|match|matches|score|scores|today|now|ongoing|right|currently|update|updates|check|tell|me|about|for|in)\b/gi, "").trim();
      return { tool: "valorant_esports", args: { team } };
    }

    if (/\b(free\s+games?|game\s+giveaways?|gaming\s+drops?)\b/i.test(raw)) {
      return { tool: "gaming_community", args: {} };
    }

    return null;
  }

  function cleanMusicTail(s) {
    return (s || "")
      .replace(/[.?!,\s]+$/g, "")
      .replace(/(?:\s+(?:please|for\s+me|right\s+now|now|po))+\s*$/i, "")
      .trim();
  }

  // ---------- Live CORS-Verified Integrations ----------
  function weatherDesc(code) {
    if (code === 0) return "Clear sky";
    if (code <= 2) return "Partly cloudy";
    if (code === 3) return "Overcast";
    if (code === 45 || code === 48) return "Foggy";
    if (code >= 51 && code <= 57) return "Drizzle";
    if (code >= 61 && code <= 67) return "Rain";
    if (code >= 80 && code <= 82) return "Rain showers";
    if (code >= 95) return "Thunderstorm";
    return "Cloudy";
  }

  async function fetchWeatherByCoordinates(lat, lon, label) {
    const url = `https://api.open-meteo.com/v1/forecast?latitude=${lat}&longitude=${lon}&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1`;
    const wr = await fetch(url);
    if (!wr.ok) throw new Error("Weather service unavailable.");
    const w = await wr.json();
    const cur = w.current || {};
    const daily = w.daily || {};
    return {
      label: (label || "Current Location").trim(),
      tempC: cur.temperature_2m ?? 0,
      feelsC: cur.apparent_temperature ?? cur.temperature_2m ?? 0,
      humidity: cur.relative_humidity_2m ?? 0,
      condition: weatherDesc(cur.weather_code ?? 0),
      hiC: daily.temperature_2m_max ? daily.temperature_2m_max[0] : null,
      loC: daily.temperature_2m_min ? daily.temperature_2m_min[0] : null,
    };
  }

  async function reverseGeocodeCity(lat, lon) {
    try {
      const r = await fetch(`https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=${lat}&longitude=${lon}&localityLanguage=en`);
      if (!r.ok) return null;
      const j = await r.json();
      const city = j.city || j.locality || j.principalSubdivision || "";
      if (!city) return null;
      return [city, j.countryName].filter(Boolean).join(", ");
    } catch {
      return null;
    }
  }

  function getBrowserCoords() {
    return new Promise((resolve) => {
      if (!navigator.geolocation) {
        resolve({ coords: null, denied: false });
        return;
      }
      navigator.geolocation.getCurrentPosition(
        (pos) => resolve({ coords: pos.coords, denied: false }),
        (err) => resolve({ coords: null, denied: err && err.code === 1 }),
        { enableHighAccuracy: false, timeout: 6000, maximumAge: 600000 }
      );
    });
  }

  async function fetchWeatherAuto() {
    const noteEl = $("locationStatusNote");
    if (state.settings.useDeviceLocation && navigator.geolocation) {
      const { coords, denied } = await getBrowserCoords();
      if (coords) {
        const label = (await reverseGeocodeCity(coords.latitude, coords.longitude)) || "Current Location";
        if (noteEl) noteEl.textContent = `Active · Showing weather for ${label}`;
        return fetchWeatherByCoordinates(coords.latitude, coords.longitude, label);
      }
      if (noteEl) {
        noteEl.textContent = denied
          ? "Location permission denied · Using fallback city below."
          : "Location unavailable · Using fallback city below.";
      }
    } else if (noteEl) {
      noteEl.textContent = "Off · Using fallback city below.";
    }
    return fetchWeather(state.settings.defaultCity);
  }

  async function fetchWeather(city) {
    const q = (city || state.settings.defaultCity || "Bacolod City").trim();
    const candidates = [q, q.replace(/\s+city$/i, "").trim()].filter(Boolean);
    let place = null;
    for (const c of candidates) {
      const r = await fetch(`https://geocoding-api.open-meteo.com/v1/search?name=${encodeURIComponent(c)}&count=1&language=en&format=json`);
      if (r.ok) {
        const j = await r.json();
        if (j.results && j.results.length) {
          place = j.results[0];
          break;
        }
      }
    }
    if (!place) throw new Error(`Couldn't find location "${q}".`);
    const label = [place.name, place.admin1, place.country].filter(Boolean).join(", ");
    return fetchWeatherByCoordinates(place.latitude, place.longitude, label);
  }

  function matchesTeamFilter(searchable, filter) {
    const f = (filter || "").trim().toLowerCase();
    if (!f) return true;
    const lower = searchable.toLowerCase();
    if (lower.includes(f)) return true;
    const tokens = f
      .replace(/\s+vs\.?\s+/g, ",")
      .replace(/\s+v\s+/g, ",")
      .split(/[,/]/)
      .map((s) => s.trim())
      .filter((s) => s.length >= 2);
    return tokens.some((t) => lower.includes(t));
  }

  async function fetchValorantLiveBrief(teamFilter = "") {
    const sections = [];
    try {
      const [liveRes, upRes, resRes, verRes] = await Promise.all([
        fetch("https://vlr.orlandomm.net/api/v1/matches?status=live").then((r) => (r.ok ? r.json() : null)).catch(() => null),
        fetch("https://vlr.orlandomm.net/api/v1/matches?status=upcoming").then((r) => (r.ok ? r.json() : null)).catch(() => null),
        fetch("https://vlr.orlandomm.net/api/v1/matches?status=results").then((r) => (r.ok ? r.json() : null)).catch(() => null),
        fetch("https://valorant-api.com/v1/version").then((r) => (r.ok ? r.json() : null)).catch(() => null),
      ]);

      // 1. LIVE NOW matches enriched with active map & exact round score
      const liveItems = ((liveRes && liveRes.data) || []).filter((m) => (m.status || "").toLowerCase() === "live");
      const matchedLive = liveItems
        .filter((m) => {
          const t1 = (m.teams && m.teams[0] && m.teams[0].name) || "";
          const t2 = (m.teams && m.teams[1] && m.teams[1].name) || "";
          return matchesTeamFilter(`${t1} ${t2} ${m.tournament || ""}`, teamFilter);
        })
        .slice(0, 4);

      if (matchedLive.length) {
        const detailed = await Promise.all(
          matchedLive.map(async (m) => {
            try {
              const dr = await fetch(`https://vlr.orlandomm.net/api/v1/matches/${m.id}`);
              if (dr.ok) {
                const dj = await dr.json();
                const d = dj.data;
                if (d && d.teams && d.teams.length >= 2) {
                  const t1 = d.teams[0].name || "TBD";
                  const t2 = d.teams[1].name || "TBD";
                  const maps = d.maps || [];
                  const active =
                    maps.find((mp) => (mp.rounds || []).length > 0 && !["completed", "finished"].includes((mp.status || "").toLowerCase())) ||
                    maps[0];
                  let mapName = (active && active.name) || "";
                  if (/^(unknown|tbd)$/i.test(mapName)) mapName = "";
                  let scoreText = `${t1} vs ${t2}`;
                  if (active && active.teams && active.teams.length >= 2) {
                    const mt = active.teams;
                    const r1 = mt[0].score ?? ((mt[0].roundsCt || 0) + (mt[0].roundsT || 0));
                    const r2 = mt[1].score ?? ((mt[1].roundsCt || 0) + (mt[1].roundsT || 0));
                    scoreText = `${t1} ${r1} - ${r2} ${t2}`;
                  }
                  const ev = [d.event && d.event.name, d.event && d.event.series, d.format].filter(Boolean).join(" — ");
                  return `- LIVE: ${scoreText}${mapName ? ` on ${mapName}` : ""}${ev ? ` | ${ev}` : ""}`;
                }
              }
            } catch {
              // fallback below
            }
            const t1 = (m.teams && m.teams[0] && m.teams[0].name) || "TBD";
            const t2 = (m.teams && m.teams[1] && m.teams[1].name) || "TBD";
            const s1 = (m.teams && m.teams[0] && m.teams[0].score) || "0";
            const s2 = (m.teams && m.teams[1] && m.teams[1].score) || "0";
            return `- LIVE: ${t1} ${s1} - ${s2} ${t2} | ${m.tournament || ""}`;
          })
        );
        sections.push("LIVE NOW — Ongoing Valorant Matches:\n" + detailed.join("\n"));
      }

      const fmtList = (arr, max) =>
        (arr || [])
          .map((m) => {
            const t1 = (m.teams && m.teams[0] && m.teams[0].name) || "TBD";
            const t2 = (m.teams && m.teams[1] && m.teams[1].name) || "TBD";
            const s1 = m.teams && m.teams[0] && m.teams[0].score;
            const s2 = m.teams && m.teams[1] && m.teams[1].score;
            const core = s1 != null && s2 != null && s1 !== "" ? `${t1} ${s1} - ${s2} ${t2}` : `${t1} vs ${t2}`;
            return [core, m.tournament, m.in || m.ago].filter(Boolean).join(" | ");
          })
          .filter((line) => matchesTeamFilter(line, teamFilter))
          .slice(0, max)
          .map((l) => `- ${l}`);

      const upLines = fmtList(upRes && upRes.data, 4);
      if (upLines.length) sections.push("Upcoming Valorant Matches:\n" + upLines.join("\n"));

      const resLines = fmtList(resRes && resRes.data, 4);
      if (resLines.length) sections.push("Recent Valorant Results:\n" + resLines.join("\n"));

      if (verRes && verRes.data && verRes.data.version) {
        const d = verRes.data;
        sections.push(`Valorant Live Client: v${d.version} (${d.branch || "live"}, built ${(d.buildDate || "").slice(0, 10)})`);
      }
    } catch {
      // handled below
    }
    return sections.length ? sections.join("\n\n") : "Could not reach live Valorant match feeds right now.";
  }

  async function fetchGamingDrops() {
    try {
      const r = await fetch("https://www.gamerpower.com/api/giveaways?type=game&sort-by=popularity");
      if (!r.ok) throw new Error();
      const arr = await r.json();
      const lines = (arr || []).slice(0, 6).map((g) => `- ${g.title} (Normally ${g.worth || "Free"} · ${g.platforms || "PC"})`);
      return lines.length ? "Active Free Game Giveaways:\n" + lines.join("\n") : "No active giveaways right now.";
    } catch {
      return "Could not fetch free game giveaways right now.";
    }
  }

  async function fetchWikipediaSummary(topic) {
    const clean = (topic || "").trim();
    if (!clean) return "No search topic provided.";
    try {
      const s = await fetch(`https://en.wikipedia.org/w/api.php?action=opensearch&search=${encodeURIComponent(clean)}&limit=1&origin=*`);
      const sj = await s.json();
      const title = (sj && sj[1] && sj[1][0]) || clean;
      const r = await fetch(`https://en.wikipedia.org/api/rest_v1/page/summary/${encodeURIComponent(title)}`);
      if (!r.ok) return `No summary found for "${clean}".`;
      const j = await r.json();
      return `${j.title || title}: ${j.extract || "No summary available."}`;
    } catch {
      return `Web lookup failed for "${clean}".`;
    }
  }

  // ---------- Spotify PKCE True Autoplay (Official Web API) ----------
  const SPOTIFY_PKCE_KEY = "friday_sp_pkce_v1";

  function spotifyRedirectUri() {
    let path = (window.location.pathname || "/").replace(/\/index\.html$/i, "/");
    if (!path.endsWith("/")) path += "/";
    return window.location.origin + path;
  }

  function setSpotifyDiagnostic(msg) {
    spotifyLastDiag = msg || "";
    const note = $("spotifyStatusNote");
    if (note && spotifyLastDiag) {
      note.textContent = spotifyLastDiag;
      const isErr = /failed|expired|error|http 4|premium|denied|not registered/i.test(spotifyLastDiag);
      note.style.color = spotifyLastDiag.startsWith("✓") ? "#34d399" : (isErr ? "#f87171" : "");
    }
  }

  function base64Url(buf) {
    return btoa(String.fromCharCode(...new Uint8Array(buf)))
      .replace(/\+/g, "-")
      .replace(/\//g, "_")
      .replace(/=+$/, "");
  }

  function saveSpotifyPkceVerifier(verifier) {
    try {
      localStorage.setItem(SPOTIFY_PKCE_KEY, JSON.stringify({ verifier, ts: Date.now() }));
    } catch {}
    try {
      sessionStorage.setItem("friday_sp_verifier", verifier);
    } catch {}
  }

  function consumeSpotifyPkceVerifier() {
    let verifier = "";
    try {
      const raw = localStorage.getItem(SPOTIFY_PKCE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (parsed && parsed.verifier && Date.now() - (parsed.ts || 0) < 15 * 60 * 1000) {
          verifier = parsed.verifier;
        }
      }
      localStorage.removeItem(SPOTIFY_PKCE_KEY);
    } catch {}
    if (!verifier) {
      try {
        verifier = sessionStorage.getItem("friday_sp_verifier") || "";
        sessionStorage.removeItem("friday_sp_verifier");
      } catch {}
    }
    return verifier;
  }

  async function startSpotifyPkceLogin() {
    const clientId = (state.settings.spotifyClientId || "").trim();
    if (!clientId) {
      setSpotifyDiagnostic("Paste your Spotify Developer Client ID first.");
      return;
    }
    const rand = new Uint8Array(48);
    crypto.getRandomValues(rand);
    const verifier = base64Url(rand);
    const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
    const challenge = base64Url(digest);
    saveSpotifyPkceVerifier(verifier);
    const params = new URLSearchParams({
      client_id: clientId,
      response_type: "code",
      redirect_uri: spotifyRedirectUri(),
      scope: "user-modify-playback-state user-read-playback-state",
      code_challenge_method: "S256",
      code_challenge: challenge,
    });
    window.location.href = `https://accounts.spotify.com/authorize?${params.toString()}`;
  }

  async function handleSpotifyCallbackIfPresent() {
    const params = new URLSearchParams(window.location.search);
    const oauthErr = params.get("error");
    const code = params.get("code");
    if (!oauthErr && !code) return;
    window.history.replaceState({}, document.title, spotifyRedirectUri());

    if (oauthErr) {
      setSpotifyDiagnostic(`Spotify login error: ${oauthErr}. Check your Redirect URI (${spotifyRedirectUri()}) in Spotify Developer Dashboard.`);
      return;
    }
    const verifier = consumeSpotifyPkceVerifier();
    const clientId = (state.settings.spotifyClientId || "").trim();
    if (!verifier || !clientId) {
      setSpotifyDiagnostic("Spotify login completed in a separate Safari session — tap Connect Spotify again inside this tab.");
      return;
    }
    try {
      const body = new URLSearchParams({
        grant_type: "authorization_code",
        code,
        redirect_uri: spotifyRedirectUri(),
        client_id: clientId,
        code_verifier: verifier,
      });
      const r = await fetch("https://accounts.spotify.com/api/token", {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: body.toString(),
      });
      if (!r.ok) {
        const raw = (await r.text()).slice(0, 120);
        setSpotifyDiagnostic(`Spotify token exchange failed (HTTP ${r.status}): ${raw}`);
        return;
      }
      const j = await r.json();
      state.settings.spotifyAccessToken = j.access_token || "";
      if (j.refresh_token) state.settings.spotifyRefreshToken = j.refresh_token;
      state.settings.spotifyExpiresAt = Date.now() + (j.expires_in || 3600) * 1000;
      saveState();
      setSpotifyDiagnostic("✓ Spotify connected — hands-free automatic playback enabled.");
      syncSettingsUI();
    } catch (err) {
      setSpotifyDiagnostic(`Spotify token network error: ${err.message || "failed"}`);
    }
  }

  async function getValidSpotifyToken(forceRefresh = false) {
    if (!state.settings.spotifyClientId || !state.settings.spotifyAccessToken) {
      return { status: "not_linked", token: null, error: "" };
    }
    if (!forceRefresh && Date.now() < (state.settings.spotifyExpiresAt || 0) - 60000) {
      return { status: "ok", token: state.settings.spotifyAccessToken, error: "" };
    }
    if (!state.settings.spotifyRefreshToken) {
      const msg = "Spotify session expired — open Control Center and tap Connect Spotify.";
      setSpotifyDiagnostic(msg);
      return { status: "auth_expired", token: null, error: msg };
    }
    try {
      const body = new URLSearchParams({
        grant_type: "refresh_token",
        refresh_token: state.settings.spotifyRefreshToken,
        client_id: state.settings.spotifyClientId.trim(),
      });
      const r = await fetch("https://accounts.spotify.com/api/token", {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: body.toString(),
      });
      if (!r.ok) {
        const raw = (await r.text()).slice(0, 110);
        const msg = `Spotify token refresh failed (HTTP ${r.status}): ${raw} — tap Connect Spotify in Control Center.`;
        setSpotifyDiagnostic(msg);
        return { status: "auth_expired", token: null, error: msg };
      }
      const j = await r.json();
      state.settings.spotifyAccessToken = j.access_token || "";
      if (j.refresh_token) state.settings.spotifyRefreshToken = j.refresh_token;
      state.settings.spotifyExpiresAt = Date.now() + (j.expires_in || 3600) * 1000;
      saveState();
      return { status: "ok", token: state.settings.spotifyAccessToken, error: "" };
    } catch (err) {
      const msg = `Spotify refresh network error: ${err.message || "offline"}`;
      setSpotifyDiagnostic(msg);
      return { status: "network_error", token: null, error: msg };
    }
  }

  function normalizeMusicStr(s) {
    return (s || "")
      .normalize("NFD")
      .replace(/[\u0300-\u036f]/g, "")
      .toLowerCase()
      .replace(/[^a-z0-9\s]+/g, " ")
      .replace(/\s+/g, " ")
      .trim();
  }

  function splitSongTitleArtist(raw) {
    const cleaned = (raw || "")
      .replace(/\s+(?:on|in|using)\s+(?:spotify|apple\s+music|youtube\s+music)\b.*$/i, "")
      .replace(/^[\s"']+|[\s.?!,"']+$/g, "");
    const m = cleaned.match(/^(.+?)\s+by\s+(.+)$/i);
    if (m && m[1].trim() && m[2].trim()) {
      return { title: m[1].trim(), artist: m[2].trim() };
    }
    return { title: cleaned, artist: "" };
  }

  function pickBestSpotifyCandidate(query, items, minScore = 65) {
    const { title: rawTitle, artist: rawArtist } = splitSongTitleArtist(query);
    const qTitle = normalizeMusicStr(rawTitle);
    const qCollapsed = qTitle.replace(/\s+/g, "");
    const qArtist = normalizeMusicStr(rawArtist);
    const qTitleTokens = qTitle.split(" ").filter(Boolean);
    const qArtistTokens = qArtist.split(" ").filter(Boolean);
    const qAllTokens = normalizeMusicStr(`${rawTitle} ${rawArtist}`).split(" ").filter(Boolean);
    const wantsVariant = /(karaoke|instrumental|remix|sped up|slowed|acoustic|live|cover)/i.test(qTitle);

    let best = null;
    let bestScore = -9999;

    for (const item of items || []) {
      if (!item || !item.id || !item.name) continue;
      const artistStr = (item.artists || []).map((a) => a.name).join(", ");
      const cTitle = normalizeMusicStr(item.name);
      const cBase = normalizeMusicStr(item.name.split("(")[0].split(" - ")[0]);
      const cCollapsed = cTitle.replace(/\s+/g, "");
      const cBaseCollapsed = cBase.replace(/\s+/g, "");
      const cArtist = normalizeMusicStr(artistStr);
      const cCombined = `${cTitle} ${cArtist}`;

      let score = 0;
      let titleMatched = false;
      if (cTitle === qTitle || cBase === qTitle || cCollapsed === qCollapsed || cBaseCollapsed === qCollapsed) {
        score += 120;
        titleMatched = true;
      } else if (cTitle.startsWith(qTitle + " ") || cBase.startsWith(qTitle + " ")) {
        score += 95;
        titleMatched = true;
      } else if (qTitleTokens.length) {
        const hits = qTitleTokens.filter((tok) => new RegExp(`\\b${tok.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")}\\b`).test(cTitle)).length;
        if (hits === qTitleTokens.length) {
          score += 85;
          titleMatched = true;
        } else if (!qArtist && qAllTokens.length >= 2 && qAllTokens.every((t) => cCombined.includes(t))) {
          score += 110;
          titleMatched = true;
        } else if (!qArtist && cArtist === qTitle) {
          score += 90;
          titleMatched = true;
        } else if (hits * 2 >= qTitleTokens.length && qTitleTokens.length >= 2) {
          score += 45;
          titleMatched = true;
        }
      }
      if (!titleMatched) score -= 90;

      if (qArtist) {
        const artistHit =
          cArtist === qArtist ||
          cArtist.includes(qArtist) ||
          qArtist.includes(cArtist) ||
          (qArtistTokens.length > 0 && qArtistTokens.every((t) => cArtist.includes(t)));
        score += artistHit ? 110 : -130;
      }

      if (!wantsVariant && /(karaoke|instrumental|sped up|slowed|tribute|cover|8d audio)/i.test(`${cTitle} ${cArtist}`)) {
        score -= 65;
      }

      score += Math.min(10, Math.max(0, Math.floor((item.popularity || 50) / 10)));
      if (score >= minScore && score > bestScore) {
        bestScore = score;
        best = { id: item.id, title: item.name, artist: artistStr };
      }
    }
    return best;
  }

  async function findSpotifyDeviceWeb(token) {
    try {
      const r = await fetch("https://api.spotify.com/v1/me/player/devices", {
        headers: { Authorization: `Bearer ${token}` },
      });
      if (!r.ok) return null;
      const j = await r.json();
      const devices = (j.devices || []).filter((d) => d && d.id && !d.is_restricted);
      if (!devices.length) return null;
      devices.sort((a, b) => {
        if (!!a.is_active !== !!b.is_active) return a.is_active ? -1 : 1;
        const aPhone = (a.type || "").toLowerCase() === "smartphone";
        const bPhone = (b.type || "").toLowerCase() === "smartphone";
        return aPhone === bPhone ? 0 : aPhone ? -1 : 1;
      });
      return devices[0];
    } catch {
      return null;
    }
  }

  async function transferSpotifyPlaybackWeb(deviceId, token) {
    try {
      const r = await fetch("https://api.spotify.com/v1/me/player", {
        method: "PUT",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({ device_ids: [deviceId], play: false }),
      });
      return r.ok;
    } catch {
      return false;
    }
  }

  async function playSpotifyTrackWeb(id, token) {
    const tryPlay = (deviceId) =>
      fetch(`https://api.spotify.com/v1/me/player/play${deviceId ? `?device_id=${encodeURIComponent(deviceId)}` : ""}`, {
        method: "PUT",
        headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
        body: JSON.stringify({ uris: [`spotify:track:${id}`] }),
      });

    let pr = await tryPlay(null);
    let activeDevName = "";
    if (pr.status === 404) {
      const dev = await findSpotifyDeviceWeb(token);
      if (dev && dev.id) {
        activeDevName = dev.name || "";
        pr = await tryPlay(dev.id);
        if (!pr.ok && (pr.status === 404 || pr.status === 403)) {
          const transferred = await transferSpotifyPlaybackWeb(dev.id, token);
          if (transferred) {
            await new Promise((res) => setTimeout(res, 300));
            pr = await tryPlay(dev.id);
          }
        }
      }
    }
    if (pr.ok) return { kind: "playing", deviceName: activeDevName };
    const errRaw = (await pr.text()).slice(0, 140);
    if (pr.status === 401) return { kind: "auth_expired", status: 401, detail: errRaw };
    if (pr.status === 403 && errRaw.toUpperCase().includes("PREMIUM")) {
      return { kind: "premium_required", status: 403, detail: errRaw };
    }
    if (pr.status === 404) return { kind: "needs_wake", status: 404, detail: errRaw };
    return { kind: "failed", status: pr.status, detail: errRaw };
  }

  async function retryPendingSpotifyAutoplay(track, btnEl) {
    if (btnEl) {
      btnEl.disabled = true;
      btnEl.textContent = "Starting playback…";
    }
    const auth = await getValidSpotifyToken();
    if (!auth.token) {
      if (btnEl) {
        btnEl.disabled = false;
        btnEl.textContent = "Reconnect in Control Center";
      }
      return false;
    }
    const res = await playSpotifyTrackWeb(track.id, auth.token);
    if (res.kind === "playing") {
      pendingSpotifyAutoplay = null;
      const devTag = res.deviceName ? ` (${res.deviceName})` : "";
      setSpotifyDiagnostic(`✓ Auto-playing "${track.title}"${devTag}`);
      if (btnEl) {
        btnEl.textContent = `✓ Playing${devTag}`;
        btnEl.disabled = true;
      }
      return true;
    }
    if (btnEl) {
      btnEl.disabled = false;
      btnEl.textContent = res.kind === "premium_required" ? "Premium required" : "▶ Play Now (Retry)";
    }
    if (res.kind === "premium_required") {
      setSpotifyDiagnostic("Spotify HTTP 403: Spotify Premium is required for automatic play.");
    } else if (res.kind === "needs_wake") {
      setSpotifyDiagnostic("Spotify still sleeping (HTTP 404) — open Spotify once on iPhone, then tap Play Now.");
    } else {
      setSpotifyDiagnostic(`Spotify play HTTP ${res.status || "?"}: ${res.detail || "failed"}`);
    }
    return false;
  }

  async function resolveAndPlaySpotifyWeb(query) {
    let auth = await getValidSpotifyToken();
    if (auth.status === "not_linked") return null;
    if (!auth.token) {
      return {
        text: auth.error || "Spotify session expired — open Control Center and tap Connect Spotify.",
        source: "Spotify",
        skipAutoSpeak: true,
      };
    }

    try {
      const { title: rawTitle, artist: rawArtist } = splitSongTitleArtist(query);
      const qTitle = rawTitle.replace(/"/g, "").trim();
      const qArtist = rawArtist.replace(/"/g, "").trim();
      const queriesToTry = qArtist ? [`track:"${qTitle}" artist:"${qArtist}"`, `${qTitle} ${qArtist}`] : [qTitle];
      const collected = [];
      const seen = new Set();
      let matched = null;
      let lastSearchErr = "";

      for (const qStr of queriesToTry) {
        let sr = await fetch(`https://api.spotify.com/v1/search?q=${encodeURIComponent(qStr)}&type=track&limit=10`, {
          headers: { Authorization: `Bearer ${auth.token}` },
        });
        if (sr.status === 401) {
          auth = await getValidSpotifyToken(true);
          if (auth.token) {
            sr = await fetch(`https://api.spotify.com/v1/search?q=${encodeURIComponent(qStr)}&type=track&limit=10`, {
              headers: { Authorization: `Bearer ${auth.token}` },
            });
          }
        }
        if (!sr.ok) {
          const bodySnippet = (await sr.text()).slice(0, 120);
          lastSearchErr = `Spotify search HTTP ${sr.status}: ${bodySnippet}`;
          if (sr.status === 401 || sr.status === 403) break;
          continue;
        }
        const sj = await sr.json();
        for (const it of (sj.tracks && sj.tracks.items) || []) {
          if (it && it.id && !seen.has(it.id)) {
            seen.add(it.id);
            collected.push(it);
          }
        }
        matched = pickBestSpotifyCandidate(query, collected, 95);
        if (matched) break;
      }
      if (!matched) matched = pickBestSpotifyCandidate(query, collected, 65);
      if (!matched) {
        if (lastSearchErr) {
          setSpotifyDiagnostic(lastSearchErr);
          const extra = lastSearchErr.includes("HTTP 403")
            ? " Check that your Spotify account email is allowlisted in Spotify Developer Dashboard → User Management."
            : lastSearchErr.includes("HTTP 401")
              ? " Open Control Center and tap Connect Spotify to refresh your login."
              : "";
          return {
            text: `Spotify couldn't search right now (${lastSearchErr}).${extra}`,
            source: "Spotify",
            actionUrl: `https://open.spotify.com/search/${encodeURIComponent(query)}`,
            actionLabel: `Open "${query}" in Spotify`,
            skipAutoSpeak: true,
          };
        }
        setSpotifyDiagnostic(`Spotify search returned ${collected.length} tracks but none matched "${query}".`);
        return {
          text: `Spotify didn't return an exact match for "${query}" (${collected.length} candidates checked). Tap below to check Spotify directly.`,
          source: "Spotify",
          actionUrl: `https://open.spotify.com/search/${encodeURIComponent(query)}`,
          actionLabel: `Search "${query}" in Spotify`,
          skipAutoSpeak: true,
        };
      }

      const { id, title, artist } = matched;
      const webTrackUrl = `https://open.spotify.com/track/${id}`;
      const playOutcome = await playSpotifyTrackWeb(id, auth.token);

      if (playOutcome.kind === "playing") {
        pendingSpotifyAutoplay = null;
        const devTag = playOutcome.deviceName ? ` (${playOutcome.deviceName})` : "";
        setSpotifyDiagnostic(`✓ Auto-playing "${title}"${devTag}`);
        return {
          text: `Now playing "${title}"${artist ? ` by ${artist}` : ""} on Spotify${devTag}.`,
          source: "Spotify",
          actionUrl: webTrackUrl,
          actionLabel: `Open "${title}" in Spotify`,
          skipAutoSpeak: true,
        };
      }
      if (playOutcome.kind === "premium_required") {
        setSpotifyDiagnostic("Spotify HTTP 403: Spotify Premium is required by Spotify for automatic playback.");
        return {
          text: `Found "${title}"${artist ? ` by ${artist}` : ""} on Spotify — Spotify requires Spotify Premium for automatic play control on iOS.`,
          source: "Spotify",
          actionUrl: webTrackUrl,
          actionLabel: `Open "${title}" in Spotify`,
          skipAutoSpeak: true,
        };
      }
      if (playOutcome.kind === "auth_expired") {
        setSpotifyDiagnostic("Spotify session expired (HTTP 401) — tap Connect Spotify in Control Center.");
        return {
          text: `Found "${title}"${artist ? ` by ${artist}` : ""}, but your Spotify session expired. Reconnect Spotify in Control Center for autoplay.`,
          source: "Spotify",
          actionUrl: webTrackUrl,
          actionLabel: `Open "${title}" in Spotify`,
          skipAutoSpeak: true,
        };
      }
      if (playOutcome.kind === "needs_wake") {
        pendingSpotifyAutoplay = { id, title, artist, ts: Date.now() };
        setSpotifyDiagnostic(`iPhone Spotify is asleep (HTTP 404). Tap "Wake & Auto-Play" to launch Spotify & start "${title}".`);
        return {
          text: `Found "${title}"${artist ? ` by ${artist}` : ""} — Spotify is asleep on your iPhone right now. Tap "Wake & Auto-Play" below (or play once in Spotify so Spotify Connect stays awake).`,
          source: "Spotify",
          actionUrl: webTrackUrl,
          actionLabel: `Wake & Auto-Play "${title}"`,
          spotifyTrack: { id, title, artist, webUrl: webTrackUrl },
          skipAutoSpeak: true,
        };
      }
      setSpotifyDiagnostic(`Spotify play HTTP ${playOutcome.status || "?"}: ${playOutcome.detail || "failed"}`);
      return {
        text: `Found "${title}"${artist ? ` by ${artist}` : ""} (Spotify HTTP ${playOutcome.status || "?"}: ${playOutcome.detail || "playback unavailable"}).`,
        source: "Spotify",
        actionUrl: webTrackUrl,
        actionLabel: `Open "${title}" in Spotify`,
        spotifyTrack: { id, title, artist, webUrl: webTrackUrl },
        skipAutoSpeak: true,
      };
    } catch (err) {
      setSpotifyDiagnostic(`Spotify error: ${err.message || "network failed"}`);
      return {
        text: `Spotify request failed (${err.message || "network error"}).`,
        source: "Spotify",
        actionUrl: `https://open.spotify.com/search/${encodeURIComponent(query)}`,
        actionLabel: `Search "${query}" in Spotify`,
        skipAutoSpeak: true,
      };
    }
  }

  // ---------- Tool Executor ----------
  async function executeTool(name, args) {
    switch (name) {
      case "play_music": {
        const q = (args.query || "").trim();
        const appHint = (args.app || "").toLowerCase();
        if (!q) return { text: "Tell me which song or artist you want to play.", source: "Spotify" };

        if (appHint.includes("apple")) {
          try {
            const ir = await fetch(`https://itunes.apple.com/search?term=${encodeURIComponent(q)}&media=music&entity=song&limit=1`);
            if (ir.ok) {
              const ij = await ir.json();
              const hit = ij.results && ij.results[0];
              if (hit && hit.trackViewUrl) {
                return {
                  text: `Found "${hit.trackName}" by ${hit.artistName} on Apple Music.`,
                  source: "Apple Music",
                  actionUrl: hit.trackViewUrl,
                  actionLabel: `Open "${hit.trackName}" in Apple Music`,
                  skipAutoSpeak: true,
                };
              }
            }
          } catch {}
        }

        const connectedRes = await resolveAndPlaySpotifyWeb(q);
        if (connectedRes) return connectedRes;

        const enc = encodeURIComponent(q);
        return {
          text: `Ready to open "${q}" in Spotify. Connect your Spotify Client ID in Control Center for true hands-free automatic play on iOS.`,
          source: "Spotify",
          actionUrl: `https://open.spotify.com/search/${enc}`,
          actionLabel: `Open "${q}" in Spotify`,
          skipAutoSpeak: true,
        };
      }
      case "get_weather": {
        try {
          const explicitCity = (args.city || "").trim();
          const w = explicitCity ? await fetchWeather(explicitCity) : await fetchWeatherAuto();
          if (!explicitCity) {
            liveWeather = w;
            updateTelemetryPill();
          }
          const range = w.hiC != null && w.loC != null ? ` Today's range: ${Math.round(w.loC)}°C – ${Math.round(w.hiC)}°C.` : "";
          return {
            text: `${w.label}: ${Math.round(w.tempC)}°C (feels like ${Math.round(w.feelsC)}°C), ${w.condition}, humidity ${w.humidity}%.${range}`,
            source: "Open-Meteo",
          };
        } catch (err) {
          return { text: err.message || "Weather lookup failed.", source: "Open-Meteo" };
        }
      }
      case "valorant_esports": {
        const text = await fetchValorantLiveBrief(args.team || "");
        return { text, source: "VLR.gg · Riot" };
      }
      case "gaming_community": {
        const text = await fetchGamingDrops();
        return { text, source: "GamerPower" };
      }
      case "web_research": {
        const text = await fetchWikipediaSummary(args.query || "");
        return { text, source: "Wikipedia" };
      }
      case "calculate": {
        try {
          const val = evaluateMath(args.expression || "");
          const fmt = Number.isInteger(val) ? String(val) : Number(val.toPrecision(8)).toString();
          return { text: `${args.expression} = ${fmt}`, source: "Local" };
        } catch (err) {
          return { text: `Calculation error: ${err.message}`, source: "Local" };
        }
      }
      case "clock": {
        const now = new Date();
        return {
          text: `Local time: ${now.toLocaleString("en-US", { weekday: "long", month: "short", day: "numeric", year: "numeric", hour: "numeric", minute: "2-digit" })}.`,
          source: "Local",
        };
      }
      case "add_note": {
        const title = (args.title || "").trim();
        if (!title) return { text: "Tell me what you want to save.", source: "Local" };
        const dt = resolveRelativeDate(title);
        state.notes.unshift({ id: "n_" + Date.now(), title, done: false, dueIso: dt ? dt.iso : "", dueLabel: dt ? dt.label : "" });
        saveState();
        renderVaults();
        return {
          text: dt ? `Saved note: "${title}" — scheduled for ${dt.label}.` : `Saved note: "${title}".`,
          source: "Local",
        };
      }
      case "list_notes": {
        const open = state.notes.filter((n) => !n.done);
        if (!open.length) return { text: "You have no open notes right now.", source: "Local" };
        return {
          text: "Open Notes:\n" + open.map((n) => `- ${n.title}${n.dueLabel ? ` (${n.dueLabel})` : ""}`).join("\n"),
          source: "Local",
        };
      }
      case "save_memory": {
        const key = (args.key || "fact").trim();
        const value = (args.value || "").trim();
        if (!value) return { text: "Nothing to remember.", source: "Local" };
        const idx = state.memory.findIndex((m) => m.key.toLowerCase() === key.toLowerCase());
        if (idx >= 0) state.memory[idx].value = value;
        else state.memory.unshift({ id: "m_" + Date.now(), key, value });
        saveState();
        renderVaults();
        return { text: `Remembered ${key}: ${value}.`, source: "Local" };
      }
      case "search_memory": {
        if (!state.memory.length) return { text: "Your local memory vault is empty right now.", source: "Local" };
        return {
          text: "Saved Memory:\n" + state.memory.map((m) => `- ${m.key}: ${m.value}`).join("\n"),
          source: "Local",
        };
      }
      default:
        return { text: `Unknown tool: ${name}`, source: "Local" };
    }
  }

  // ---------- Gemini & OpenAI BYOK Engine ----------
  function buildSystemPrompt() {
    const nick = state.settings.nickname || "boss";
    const lines = [
      "You are FRIDAY — sharp, warm, composed, hyper-accurate personal pocket AI for iPhone (Tony Stark's FRIDAY & JARVIS elevated).",
      `Address the user naturally as "${nick}" when appropriate. Avoid raw markdown asterisks or # headings; separate distinct items into clean 2-3 sentence paragraphs for crisp HUD cards.`,
      "Use live tools directly instead of telling the user to visit another website. For Valorant, always lead with LIVE NOW ongoing matches (exact map and round score) first.",
      `Current local time: ${new Date().toLocaleString("en-US", { weekday: "long", month: "short", day: "numeric", year: "numeric", hour: "numeric", minute: "2-digit" })}`,
      `Default city: ${state.settings.defaultCity}`,
    ];
    if (state.memory.length) {
      lines.push("Saved memory:\n" + state.memory.slice(0, 12).map((m) => `- ${m.key}: ${m.value}`).join("\n"));
    }
    const openNotes = state.notes.filter((n) => !n.done);
    if (openNotes.length) {
      lines.push("Open notes:\n" + openNotes.slice(0, 8).map((n) => `- ${n.title}${n.dueLabel ? ` [${n.dueLabel}]` : ""}`).join("\n"));
    }
    return lines.join("\n");
  }

  const GEMINI_TOOLS = [
    { name: "valorant_esports", description: "Fetch real-time LIVE ongoing Valorant matches (exact active map & round score), upcoming schedule, recent results, and client version.", parameters: { type: "OBJECT", properties: { team: { type: "STRING", description: "Optional team filter e.g. ENVY vs LOUD" } } } },
    { name: "get_weather", description: "Fetch live weather and temperature range for any city.", parameters: { type: "OBJECT", properties: { city: { type: "STRING", description: "City name" } } } },
    { name: "play_music", description: "Open and play a song or artist on Spotify.", parameters: { type: "OBJECT", properties: { query: { type: "STRING" } }, required: ["query"] } },
    { name: "gaming_community", description: "Fetch active free PC game giveaways." },
    { name: "web_research", description: "Look up factual summaries from Wikipedia.", parameters: { type: "OBJECT", properties: { query: { type: "STRING" } }, required: ["query"] } },
    { name: "add_note", description: "Save a local note with automatic relative date resolution.", parameters: { type: "OBJECT", properties: { title: { type: "STRING" } }, required: ["title"] } },
    { name: "list_notes", description: "List open local notes." },
    { name: "save_memory", description: "Save a personal fact to local memory.", parameters: { type: "OBJECT", properties: { key: { type: "STRING" }, value: { type: "STRING" } }, required: ["key", "value"] } },
    { name: "calculate", description: "Evaluate an arithmetic expression.", parameters: { type: "OBJECT", properties: { expression: { type: "STRING" } }, required: ["expression"] } },
  ];

  function scoreGeminiModel(name) {
    const l = (name || "").toLowerCase();
    let score = 0;
    if (l === "gemini-flash-latest") score += 360;
    if (l.includes("flash")) score += 220;
    if (l.includes("flash-lite")) score += 15;
    if (l.includes("hydrogen")) score += 160;
    if (l.includes("pro") || l.includes("neon") || l.includes("carbon") || l.includes("argon")) score += 110;
    if (l.startsWith("gemini-3")) score += 130;
    else if (l.startsWith("gemini-4")) score += 120;
    else if (l.startsWith("gemini-2.5")) score += 90;
    else if (l.startsWith("gemini-2.0")) score += 60;
    if (!l.includes("preview") && !l.includes("exp") && !l.includes("-00")) score += 30;
    return score;
  }

  function filterAndRankGeminiModels(rawNames) {
    const seen = new Set();
    const cleaned = (rawNames || [])
      .map((n) => String(n || "").replace(/^models\//i, "").trim())
      .filter((n) => {
        if (!n) return false;
        const k = n.toLowerCase();
        if (seen.has(k)) return false;
        seen.add(k);
        return true;
      });
    const filtered = cleaned.filter((n) => {
      const l = n.toLowerCase();
      return l.startsWith("gemini-") && !EXCLUDED_GEMINI_TOKENS.some((tok) => l.includes(tok));
    });
    const pool = filtered.length ? filtered : cleaned;
    return pool.sort((a, b) => scoreGeminiModel(b) - scoreGeminiModel(a));
  }

  function extractGeminiErrorMessage(rawText, status) {
    try {
      const j = JSON.parse(rawText);
      if (j && j.error && j.error.message) return String(j.error.message).trim();
    } catch {}
    const clean = String(rawText || "").replace(/\s+/g, " ").trim();
    return clean ? clean.slice(0, 160) : `HTTP ${status}`;
  }

  async function fetchLiveGeminiModels() {
    const key = (state.settings.geminiKey || "").trim();
    if (!key) throw new Error("Paste your Gemini API key first.");
    const r = await fetch("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100", {
      headers: { "x-goog-api-key": key },
    });
    if (!r.ok) {
      const msg = extractGeminiErrorMessage(await r.text(), r.status);
      throw new Error(`HTTP ${r.status}: ${msg}`);
    }
    const j = await r.json();
    const rawNames = (j.models || [])
      .filter((m) => !m.supportedGenerationMethods || m.supportedGenerationMethods.includes("generateContent"))
      .map((m) => m.name);
    const ranked = filterAndRankGeminiModels(rawNames);
    if (ranked.length) {
      cachedLiveGeminiModels = ranked;
      state.geminiModels = ranked;
      saveState();
    }
    return ranked;
  }

  function buildGeminiFallbackChain(failedModel, liveModels) {
    const failedNorm = String(failedModel || "").replace(/^models\//i, "").trim().toLowerCase();
    const seen = new Set([failedNorm]);
    const out = [];
    for (const c of [...(liveModels || []), ...PRESET_GEMINI_MODELS]) {
      const clean = String(c || "").replace(/^models\//i, "").trim();
      const k = clean.toLowerCase();
      if (clean && !seen.has(k)) {
        seen.add(k);
        out.push(clean);
      }
    }
    return out;
  }

  async function callGeminiOnce(model, history, prompt, toolRounds, includeTools, allowThinking = true, inlineSystem = false) {
    const cleanModel = String(model || DEFAULT_GEMINI_MODEL).replace(/^models\//i, "").trim() || DEFAULT_GEMINI_MODEL;
    const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(cleanModel)}:generateContent`;

    // Strictly alternate user <-> model turns (merge consecutive same-role entries)
    const merged = [];
    for (const m of history.slice(-8)) {
      if (m.isError || !m.content) continue;
      const role = m.role === "user" ? "user" : "model";
      if (!merged.length && role !== "user") continue;
      if (merged.length && merged[merged.length - 1].role === role) {
        merged[merged.length - 1].text += "\n" + m.content;
      } else {
        merged.push({ role, text: m.content });
      }
    }
    if (merged.length && merged[merged.length - 1].role === "user") merged.pop();

    const contents = merged.map((h) => ({ role: h.role, parts: [{ text: h.text }] }));
    const sysPrompt = buildSystemPrompt();
    const effectivePrompt = inlineSystem ? `${sysPrompt}\n\nUser: ${prompt}` : prompt;
    contents.push({ role: "user", parts: [{ text: effectivePrompt }] });
    for (const [modelContent, userParts] of toolRounds) {
      contents.push(modelContent);
      contents.push({ role: "user", parts: userParts });
    }

    const genCfg = { temperature: 0.35, maxOutputTokens: 900 };
    const lowModel = cleanModel.toLowerCase();
    const supportsThinking =
      allowThinking &&
      !modelsRejectingThinkingConfig.has(lowModel) &&
      (lowModel.startsWith("gemini-2.5-flash") || lowModel.startsWith("gemini-3.5-flash"));
    if (supportsThinking) {
      genCfg.thinkingConfig = { thinkingBudget: toolRounds.length === 0 ? 0 : 128 };
    }
    const payload = { contents, generationConfig: genCfg };
    if (!inlineSystem) payload.system_instruction = { parts: [{ text: sysPrompt }] };
    if (includeTools) payload.tools = [{ function_declarations: GEMINI_TOOLS }];

    const resp = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-goog-api-key": state.settings.geminiKey.trim() },
      body: JSON.stringify(payload),
    });
    if (!resp.ok) {
      const rawTxt = await resp.text();
      const err = new Error(extractGeminiErrorMessage(rawTxt, resp.status));
      err.status = resp.status;
      err.model = cleanModel;
      throw err;
    }
    const data = await resp.json();
    const content = data.candidates && data.candidates[0] && data.candidates[0].content;
    const parts = (content && content.parts) || [];
    const calls = [];
    const texts = [];
    for (const p of parts) {
      if (p.functionCall && p.functionCall.name) {
        calls.push({ name: p.functionCall.name, args: p.functionCall.args || {} });
      } else if (!p.thought && p.text) {
        texts.push(p.text);
      }
    }
    if (calls.length) return { kind: "tools", content, calls, modelUsed: cleanModel };
    return { kind: "text", text: texts.join("\n").trim() || "No response returned.", modelUsed: cleanModel };
  }

  async function callGemini(history, prompt, toolRounds, includeTools) {
    const initialModel = (state.settings.geminiModel || DEFAULT_GEMINI_MODEL).replace(/^models\//i, "").trim() || DEFAULT_GEMINI_MODEL;
    try {
      return await callGeminiOnce(initialModel, history, prompt, toolRounds, includeTools, true, false);
    } catch (firstErr) {
      const status = firstErr.status || 0;
      const msgLower = String(firstErr.message || "").toLowerCase();

      // 1. Auto-recover if Gemini 3.x / newer model rejects thinkingConfig
      if (status === 400 && (msgLower.includes("thinkingconfig") || msgLower.includes("thinkingbudget") || msgLower.includes("thinking_config"))) {
        modelsRejectingThinkingConfig.add(initialModel.toLowerCase());
        return callGeminiOnce(initialModel, history, prompt, toolRounds, includeTools, false, false);
      }

      // 2. Auto-recover if a model rejects tools or system_instruction
      if (status === 400 && includeTools && (msgLower.includes("function calling") || msgLower.includes("tool use") || msgLower.includes("developer instruction"))) {
        return callGeminiOnce(initialModel, history, prompt, [], false, false, true);
      }

      // 3. Automatic live model discovery + multi-model failover on 404 (deprecated), 429, 500, 503, 504
      if ([404, 429, 500, 503, 504].includes(status)) {
        setStatus("thinking", "Switching to active Gemini model…");
        let live = cachedLiveGeminiModels;
        if (!live.length) {
          try { live = await fetchLiveGeminiModels(); } catch { live = []; }
        }
        const candidates = buildGeminiFallbackChain(initialModel, live).slice(0, 4);
        for (const cand of candidates) {
          try {
            const ok = await callGeminiOnce(cand, history, prompt, toolRounds, includeTools, true, false);
            if (status === 404) {
              state.settings.geminiModel = cand;
              geminiModelLastDiag = `✓ Auto-switched from retired ${initialModel} to ${cand}`;
              saveState();
              syncSettingsUI();
            }
            return ok;
          } catch (candErr) {
            const cm = String(candErr.message || "").toLowerCase();
            if (candErr.status === 400 && (cm.includes("thinkingconfig") || cm.includes("thinkingbudget") || cm.includes("thinking_config"))) {
              modelsRejectingThinkingConfig.add(cand.toLowerCase());
              try {
                const ok2 = await callGeminiOnce(cand, history, prompt, toolRounds, includeTools, false, false);
                if (status === 404) {
                  state.settings.geminiModel = cand;
                  geminiModelLastDiag = `✓ Auto-switched from retired ${initialModel} to ${cand}`;
                  saveState();
                  syncSettingsUI();
                }
                return ok2;
              } catch {}
            }
          }
        }
      }

      const hint = status === 404 ? " Open Control Center → AI Engine and tap Load Models." : "";
      throw new Error(`Gemini error (HTTP ${status || "?"} · ${initialModel}): ${firstErr.message}${hint}`);
    }
  }

  async function runAssistantTurn(prompt) {
    // 1. Instant local / live deterministic fast-path (0ms LLM bypass)
    const local = parseLocalIntent(prompt);
    if (local) {
      setStatus("thinking", friendlyCue(local.tool));
      const res = await executeTool(local.tool, local.args);
      return {
        content: res.text,
        sources: res.source ? [res.source] : [],
        actionUrl: res.actionUrl,
        actionLabel: res.actionLabel,
        spotifyTrack: res.spotifyTrack || null,
        skipAutoSpeak: !!res.skipAutoSpeak,
      };
    }

    const history = getCurrentMessages();
    if (state.settings.provider === "offline") {
      return {
        content: "Offline Local mode is active. Weather, live Valorant scores, Spotify launch, calculator, notes, and local memory work right away; add a Gemini or OpenAI key in Control Center for open-ended chat.",
        sources: ["Local"],
      };
    }

    if (state.settings.provider === "openai") {
      const base = (state.settings.openAiUrl || "https://api.openai.com/v1").replace(/\/+$/, "");
      const msgs = [{ role: "system", content: buildSystemPrompt() }];
      for (const m of history.slice(-8)) {
        if (!m.isError) msgs.push({ role: m.role === "user" ? "user" : "assistant", content: m.content });
      }
      msgs.push({ role: "user", content: prompt });
      const headers = { "Content-Type": "application/json" };
      if (state.settings.openAiKey.trim()) headers.Authorization = `Bearer ${state.settings.openAiKey.trim()}`;
      const r = await fetch(`${base}/chat/completions`, {
        method: "POST",
        headers,
        body: JSON.stringify({ model: state.settings.openAiModel || "gpt-4o-mini", messages: msgs, temperature: 0.35 }),
      });
      if (!r.ok) throw new Error(`OpenAI-compatible request failed (HTTP ${r.status}).`);
      const j = await r.json();
      const text = j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;
      return { content: (text || "No reply.").trim(), sources: [state.settings.openAiModel || "OpenAI"] };
    }

    // Gemini provider
    if (!state.settings.geminiKey.trim()) {
      return {
        content: "Gemini key is not set yet. Tap the Control Center icon (top right) to paste your Google AI Studio key — stored strictly in your iPhone browser storage. Live Valorant scores, Bacolod weather, Spotify launch, notes, and math already work right now!",
        sources: ["Local"],
      };
    }

    const toolRounds = [];
    const sources = [];
    const evidence = [];
    let actionUrl = null;
    let actionLabel = null;
    let spotifyTrack = null;
    let skipAutoSpeak = false;

    for (let round = 0; round < 3; round++) {
      const res = await callGemini(history, prompt, toolRounds, true);
      if (res.kind === "text") {
        return { content: res.text, sources, actionUrl, actionLabel, spotifyTrack, skipAutoSpeak };
      }
      setStatus("thinking", friendlyCue(res.calls[0].name));
      const responseParts = [];
      for (const call of res.calls) {
        const out = await executeTool(call.name, call.args);
        if (out.source && !sources.includes(out.source)) sources.push(out.source);
        if (out.actionUrl) {
          actionUrl = out.actionUrl;
          actionLabel = out.actionLabel;
          spotifyTrack = out.spotifyTrack || null;
          skipAutoSpeak = !!out.skipAutoSpeak;
        }
        evidence.push(`[${call.name}]\n${out.text}`);
        responseParts.push({ functionResponse: { name: call.name, response: { status: "ok", result: out.text } } });
      }
      if (res.calls.length === 1 && res.calls[0].name === "play_music") {
        return { content: evidence[evidence.length - 1].replace(/^\[play_music\]\n/, ""), sources, actionUrl, actionLabel, spotifyTrack, skipAutoSpeak: true };
      }
      toolRounds.push([res.content, responseParts]);
    }

    // Guaranteed pure-text final synthesis pass
    setStatus("thinking", "Synthesizing verified answer…");
    const synthPrompt = `User asked: "${prompt}"\n\nVerified live tool results:\n${evidence.join("\n\n")}\n\nRespond clearly as FRIDAY grounded strictly in the live data above.`;
    const finalRes = await callGemini(history, synthPrompt, [], false);
    return { content: finalRes.text || evidence.join("\n\n"), sources, actionUrl, actionLabel, spotifyTrack, skipAutoSpeak };
  }

  function friendlyCue(tool) {
    const map = {
      play_music: "Queuing track on Spotify…",
      valorant_esports: "Checking live Valorant scores & maps…",
      get_weather: "Checking live forecast…",
      gaming_community: "Scanning active free PC game drops…",
      web_research: "Checking verified reference…",
    };
    return map[tool] || `On it, ${state.settings.nickname || "boss"}…`;
  }

  // ---------- Voice Output (ElevenLabs Neural + Browser Speech Fallback) ----------
  function sanitizeForSpeech(text) {
    return (text || "")
      .replace(/```[\s\S]*?```/g, " code snippet ")
      .replace(/[*_`#>\[\]]/g, "")
      .replace(/https?:\/\/\S+/g, "")
      .replace(/\s+/g, " ")
      .trim()
      .slice(0, 950);
  }

  function stopSpeaking() {
    if (activeAudio) {
      activeAudio.pause();
      activeAudio = null;
    }
    if (window.speechSynthesis) window.speechSynthesis.cancel();
    stopSpeakBtn.classList.add("hidden");
    if (assistantState === "speaking") setStatus("idle");
  }

  async function speakText(raw) {
    const clean = sanitizeForSpeech(raw);
    if (!clean) return;
    stopSpeaking();
    setStatus("speaking", "SPEAKING · Tap core to interrupt");
    stopSpeakBtn.classList.remove("hidden");

    if (state.settings.voiceEngine === "elevenlabs" && state.settings.elevenKey.trim()) {
      try {
        const vid = state.settings.elevenVoiceId || "Xb7hH8MSUJpSbSDYk0k2";
        const r = await fetch(`https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(vid)}?output_format=mp3_44100_128`, {
          method: "POST",
          headers: {
            "xi-api-key": state.settings.elevenKey.trim(),
            Accept: "audio/mpeg",
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            text: clean,
            model_id: "eleven_flash_v2_5",
            voice_settings: { stability: 0.48, similarity_boost: 0.78, style: 0.18, use_speaker_boost: true },
          }),
        });
        if (!r.ok) throw new Error("ElevenLabs HTTP " + r.status);
        const blob = await r.blob();
        const url = URL.createObjectURL(blob);
        const audio = new Audio(url);
        activeAudio = audio;
        audio.onended = () => {
          URL.revokeObjectURL(url);
          activeAudio = null;
          stopSpeakBtn.classList.add("hidden");
          if (assistantState === "speaking") setStatus("idle");
          resumeWakeIfEnabled();
        };
        audio.onerror = () => {
          URL.revokeObjectURL(url);
          speakBrowser(clean);
        };
        await audio.play();
        return;
      } catch {
        // Fallback to Apple / Browser TTS seamlessly
      }
    }
    speakBrowser(clean);
  }

  function speakBrowser(clean) {
    if (!window.speechSynthesis) {
      stopSpeakBtn.classList.add("hidden");
      setStatus("idle");
      return;
    }
    const utt = new SpeechSynthesisUtterance(clean);
    utt.rate = 1.02;
    const voices = window.speechSynthesis.getVoices();
    const preferred =
      voices.find((v) => /en-GB/i.test(v.lang) && /samantha|martha|serena|kate|female/i.test(v.name)) ||
      voices.find((v) => /en-GB/i.test(v.lang)) ||
      voices.find((v) => /en-US/i.test(v.lang));
    if (preferred) utt.voice = preferred;
    utt.onend = () => {
      stopSpeakBtn.classList.add("hidden");
      if (assistantState === "speaking") setStatus("idle");
      resumeWakeIfEnabled();
    };
    window.speechSynthesis.speak(utt);
  }

  // ---------- Futuristic 2-Note Chime via Web Audio API ----------
  function playWakeChime(twoNote) {
    try {
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      if (!AudioCtx) return;
      const ctx = new AudioCtx();
      const now = ctx.currentTime;
      const playTone = (freq, start, dur) => {
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = "sine";
        osc.frequency.setValueAtTime(freq, start);
        gain.gain.setValueAtTime(0.0001, start);
        gain.gain.linearRampToValueAtTime(0.18, start + dur * 0.35);
        gain.gain.exponentialRampToValueAtTime(0.0001, start + dur);
        osc.connect(gain).connect(ctx.destination);
        osc.start(start);
        osc.stop(start + dur);
      };
      if (twoNote) {
        playTone(587.33, now, 0.06);
        playTone(880.0, now + 0.055, 0.08);
      } else {
        playTone(880.0, now, 0.055);
      }
    } catch {
      // Ignore if autoplay blocked
    }
  }

  // ---------- Voice Input & Optional Foreground "Hey FRIDAY" Wake ----------
  const SpeechRec = window.SpeechRecognition || window.webkitSpeechRecognition;

  function stopWakeListener() {
    if (wakeRecognition) {
      try { wakeRecognition.onend = null; wakeRecognition.stop(); } catch {}
      wakeRecognition = null;
    }
  }

  function resumeWakeIfEnabled() {
    if (!state.settings.wakeWord || !SpeechRec || assistantState !== "idle") return;
    stopWakeListener();
    try {
      const rec = new SpeechRec();
      rec.continuous = true;
      rec.interimResults = true;
      rec.lang = state.settings.speechLocale || "en-PH";
      rec.onresult = (e) => {
        let text = "";
        for (let i = e.resultIndex; i < e.results.length; i++) {
          text += " " + e.results[i][0].transcript;
        }
        const match = extractWakeCommand(text);
        if (match.matched) {
          stopWakeListener();
          playWakeChime(true);
          if (match.command) {
            submitPrompt(match.command, true);
          } else {
            startActiveListening(false);
          }
        }
      };
      rec.onend = () => {
        wakeRecognition = null;
        if (state.settings.wakeWord && assistantState === "idle") {
          setTimeout(resumeWakeIfEnabled, 600);
        }
      };
      wakeRecognition = rec;
      rec.start();
      setStatus("idle");
    } catch {
      // Safari may require user gesture before starting speech recognition
    }
  }

  function startActiveListening(playChime = true) {
    if (!SpeechRec) {
      appendMessage({
        role: "assistant",
        content: "Voice input isn't available in this browser view. Type your request below or install the native FRIDAY iOS app (.ipa) for Apple Speech Recognition.",
        sources: ["Local"],
        timestamp: Date.now(),
      });
      return;
    }
    stopSpeaking();
    stopWakeListener();
    if (playChime) playWakeChime(false);

    latestTranscript = "";
    liveTranscriptEl.textContent = "Listening · Speak naturally…";
    listeningDock.classList.remove("hidden");
    composerBar.classList.add("hidden");
    setStatus("listening", "LISTENING · Speak now");

    const rec = new SpeechRec();
    rec.continuous = false; // Avoids iOS Safari duplicate chunk concatenation bugs!
    rec.interimResults = true;
    rec.maxAlternatives = 5;
    rec.lang = state.settings.speechLocale || "en-PH";
    const opmVocab = [
      "isa lang", "arthur nery", "multo", "cup of joe", "dionela", "tj monterde", "bini",
      "maki", "hev abi", "zack tabudlo", "ben&ben", "sb19", "earl agustin", "rob deniel",
      "adie", "sunkissed lola", "lola amour", "mr loverman", "ricky montgomery", "spotify", "valorant", "bacolod",
    ];
    rec.onresult = (e) => {
      const parts = [];
      for (let i = 0; i < e.results.length; i++) {
        const res = e.results[i];
        let bestChunk = res[0].transcript;
        let bestBonus = 0;
        for (let a = 0; a < res.length; a++) {
          const t = (res[a].transcript || "").trim();
          const low = t.toLowerCase();
          const hits = opmVocab.filter((v) => low.includes(v)).length;
          if (hits > 0 && hits * 10 - a * 2 > bestBonus) {
            bestBonus = hits * 10 - a * 2;
            bestChunk = t;
          }
        }
        parts.push(bestChunk);
      }
      latestTranscript = parts.join(" ").replace(/\s+/g, " ").trim();
      liveTranscriptEl.textContent = latestTranscript || "Listening…";
      liveAmplitude = 0.72;
      clearTimeout(silenceTimer);
      silenceTimer = setTimeout(() => finishActiveListening(), 2700);
    };
    rec.onerror = () => finishActiveListening();
    rec.onend = () => {
      if (assistantState === "listening") finishActiveListening();
    };
    recognition = rec;
    try {
      rec.start();
      clearTimeout(silenceTimer);
      silenceTimer = setTimeout(() => finishActiveListening(), 7000);
    } catch {
      finishActiveListening();
    }
  }

  function finishActiveListening() {
    clearTimeout(silenceTimer);
    if (recognition) {
      const r = recognition;
      recognition = null;
      try { r.onend = null; r.stop(); } catch {}
    }
    listeningDock.classList.add("hidden");
    composerBar.classList.remove("hidden");
    liveAmplitude = 0;
    const text = latestTranscript.trim();
    latestTranscript = "";
    if (text) {
      submitPrompt(text, true);
    } else {
      setStatus("idle");
      resumeWakeIfEnabled();
    }
  }

  // ---------- Sessions & Rendering ----------
  function getCurrentMessages() {
    return state.messagesBySession[state.activeSessionId] || [];
  }

  function appendMessage(msg) {
    if (!state.messagesBySession[state.activeSessionId]) {
      state.messagesBySession[state.activeSessionId] = [];
    }
    state.messagesBySession[state.activeSessionId].push(msg);
    const sess = state.sessions.find((s) => s.id === state.activeSessionId);
    if (sess) {
      sess.count = state.messagesBySession[state.activeSessionId].length;
      sess.updatedAt = msg.timestamp;
      if (sess.title === "New Conversation" && msg.role === "user") {
        sess.title = msg.content.slice(0, 42);
      }
    }
    saveState();
    renderConversation();
  }

  async function submitPrompt(raw, fromVoice = false) {
    const prompt = (raw || "").trim();
    if (!prompt) return;
    promptInput.value = "";
    syncComposerIcon();
    stopSpeaking();
    stopWakeListener();

    appendMessage({ role: "user", content: prompt, fromVoice, timestamp: Date.now() });
    setStatus("thinking", "Processing…");

    try {
      const res = await runAssistantTurn(prompt);
      appendMessage({
        role: "assistant",
        content: res.content,
        sources: res.sources || [],
        actionUrl: res.actionUrl || null,
        actionLabel: res.actionLabel || null,
        spotifyTrack: res.spotifyTrack || null,
        timestamp: Date.now(),
      });
      setStatus("idle");
      if (state.settings.autoSpeak && !res.skipAutoSpeak) {
        speakText(res.content);
      } else {
        resumeWakeIfEnabled();
      }
    } catch (err) {
      appendMessage({
        role: "assistant",
        content: err.message || "Request failed.",
        isError: true,
        sources: [],
        timestamp: Date.now(),
      });
      setStatus("error", "Check settings or connection");
    }
  }

  function setStatus(newState, label) {
    assistantState = newState;
    if (label) {
      statusLine = label;
    } else if (newState === "idle") {
      statusLine = state.settings.wakeWord ? "Hey FRIDAY · Ready" : "Tap core to speak";
    }

    const pills = [$("heroStatusPill"), $("compactStatusPill")];
    const texts = [$("heroStatusText"), $("compactStatusText")];
    pills.forEach((p) => {
      p.classList.remove("listening", "wake-ready");
      if (newState === "listening") p.classList.add("listening");
      else if (newState === "idle" && state.settings.wakeWord) p.classList.add("wake-ready");
    });
    texts.forEach((t) => { t.textContent = statusLine; });

    const dot = $("brandDot");
    dot.style.background =
      newState === "listening" ? "var(--listen-cyan)" :
      state.settings.wakeWord ? "var(--listen-green)" : "var(--primary)";
  }

  function renderConversation() {
    const msgs = getCurrentMessages();
    if (!msgs.length) {
      heroStage.classList.remove("hidden");
      chatStage.classList.add("hidden");
      return;
    }
    heroStage.classList.add("hidden");
    chatStage.classList.remove("hidden");
    messagesList.innerHTML = "";

    for (const msg of msgs) {
      if (msg.role === "user") {
        const row = document.createElement("div");
        row.className = "msg-row-user";
        const bubble = document.createElement("div");
        bubble.className = "user-bubble";
        bubble.textContent = msg.content;
        if (msg.fromVoice) {
          const b = document.createElement("span");
          b.className = "user-badge";
          b.textContent = "Voice";
          bubble.appendChild(b);
        }
        row.appendChild(bubble);
        messagesList.appendChild(row);
      } else {
        const stack = document.createElement("div");
        stack.className = "assistant-stack";
        const blocks = (msg.content || "").split(/\n\n+/).map((s) => s.trim()).filter(Boolean);
        const timeStr = new Date(msg.timestamp).toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
        const footerStr = [...(msg.sources || []), timeStr].filter(Boolean).join(" · ");

        blocks.forEach((block, idx) => {
          const card = document.createElement("div");
          card.className = "assistant-card" + (msg.isError ? " error" : "");
          const body = document.createElement("div");
          body.textContent = block;
          card.appendChild(body);

          if (idx === blocks.length - 1 && (msg.actionUrl || msg.spotifyTrack)) {
            const row = document.createElement("div");
            row.className = "action-btn-row";
            if (msg.actionUrl) {
              const a = document.createElement("a");
              a.className = "action-link-btn";
              a.href = msg.actionUrl;
              if (!msg.actionUrl.startsWith("spotify:")) {
                a.target = "_blank";
                a.rel = "noopener";
              }
              a.textContent = msg.actionLabel || "Open Link";
              if (msg.spotifyTrack && (msg.actionUrl.includes("/track/") || msg.actionUrl.startsWith("spotify:track:"))) {
                a.onclick = () => {
                  pendingSpotifyAutoplay = { ...msg.spotifyTrack, ts: Date.now() };
                  [1300, 2800, 4600].forEach((ms) => {
                    setTimeout(() => {
                      if (pendingSpotifyAutoplay && pendingSpotifyAutoplay.id === msg.spotifyTrack.id) {
                        retryPendingSpotifyAutoplay(msg.spotifyTrack, null);
                      }
                    }, ms);
                  });
                };
              }
              row.appendChild(a);
            }
            if (msg.spotifyTrack) {
              const retryBtn = document.createElement("button");
              retryBtn.type = "button";
              retryBtn.className = "action-link-btn action-retry-btn";
              retryBtn.textContent = "▶ Play Now";
              retryBtn.onclick = () => retryPendingSpotifyAutoplay(msg.spotifyTrack, retryBtn);
              row.appendChild(retryBtn);
            }
            card.appendChild(row);
          }

          if (idx === blocks.length - 1 && footerStr) {
            const foot = document.createElement("div");
            foot.className = "card-footer";
            foot.textContent = footerStr;
            card.appendChild(foot);
          }
          stack.appendChild(card);
        });
        messagesList.appendChild(stack);
      }
    }
    messagesList.scrollTop = messagesList.scrollHeight;
  }

  function activeDisplayCityShort() {
    if (liveWeather && liveWeather.label) {
      const detected = liveWeather.label.split(",")[0].trim();
      if (detected) return detected;
    }
    return (state.settings.defaultCity || "Bacolod").split(",")[0].trim();
  }

  function updateGreeting() {
    const nick = state.settings.nickname || "boss";
    const cityShort = activeDisplayCityShort();
    const wTag = liveWeather ? ` ${cityShort} is ${Math.round(liveWeather.tempC)}° and ${liveWeather.condition.toLowerCase()}.` : "";
    const openNotes = state.notes.filter((n) => !n.done).length;
    const nTag = openNotes ? ` You've got ${openNotes} open ${openNotes === 1 ? "note" : "notes"}.` : "";
    const hr = new Date().getHours();
    let base = `Good evening, ${nick}.`;
    if (hr < 5) base = `Late session, ${nick}.`;
    else if (hr < 12) base = `Good morning, ${nick}.`;
    else if (hr < 18) base = `Good afternoon, ${nick}.`;
    $("greetingText").textContent = `${base}${wTag}${nTag} What's on deck?`;
  }

  function updateTelemetryPill() {
    const pill = $("weatherPill");
    if (liveWeather) {
      const cityShort = activeDisplayCityShort();
      pill.textContent = `${Math.round(liveWeather.tempC)}° · ${cityShort}`;
      pill.classList.remove("hidden");
    }
    renderQuickChips();
    updateGreeting();
  }

  function renderQuickChips() {
    const cityShort = activeDisplayCityShort();
    const chips = [
      "Valorant live scores",
      `Weather in ${cityShort}`,
      "Play Multo on Spotify",
      "Free PC games",
    ];
    const box = $("quickChips");
    box.innerHTML = "";
    chips.forEach((label) => {
      const btn = document.createElement("button");
      btn.className = "chip-btn";
      btn.textContent = label;
      btn.onclick = () => submitPrompt(label);
      box.appendChild(btn);
    });
  }

  function renderSessionsModal() {
    const list = $("sessionsList");
    list.innerHTML = "";
    state.sessions.forEach((s) => {
      const row = document.createElement("div");
      row.className = "session-item" + (s.id === state.activeSessionId ? " active" : "");
      const left = document.createElement("div");
      left.innerHTML = `<div class="session-title"></div><div class="session-meta">${s.count || 0} messages</div>`;
      left.querySelector(".session-title").textContent = s.title;
      row.onclick = () => {
        state.activeSessionId = s.id;
        saveState();
        renderConversation();
        closeModal("historyModal");
      };
      const del = document.createElement("button");
      del.className = "dismiss-btn";
      del.textContent = "✕";
      del.onclick = (ev) => {
        ev.stopPropagation();
        state.sessions = state.sessions.filter((x) => x.id !== s.id);
        delete state.messagesBySession[s.id];
        if (!state.sessions.length) {
          const ns = { id: "session_" + Date.now(), title: "New Conversation", updatedAt: Date.now(), count: 0 };
          state.sessions = [ns];
          state.activeSessionId = ns.id;
          state.messagesBySession[ns.id] = [];
        } else if (state.activeSessionId === s.id) {
          state.activeSessionId = state.sessions[0].id;
        }
        saveState();
        renderSessionsModal();
        renderConversation();
      };
      row.appendChild(left);
      row.appendChild(del);
      list.appendChild(row);
    });
  }

  async function refreshBriefing() {
    const box = $("briefingContent");
    box.innerHTML = `<p class="hint-text">Pulling live weather, Valorant ongoing matches, and PC game drops…</p>`;
    const [w, val, drops] = await Promise.all([
      fetchWeatherAuto().catch(() => null),
      fetchValorantLiveBrief(),
      fetchGamingDrops(),
    ]);
    if (w) {
      liveWeather = w;
      updateTelemetryPill();
    }
    box.innerHTML = "";
    const addBlock = (title, body, foot) => {
      const el = document.createElement("div");
      el.className = "briefing-block";
      const h = document.createElement("h4");
      h.textContent = title;
      const pre = document.createElement("pre");
      pre.textContent = body;
      const f = document.createElement("div");
      f.className = "card-footer";
      f.textContent = foot;
      el.append(h, pre, f);
      box.appendChild(el);
    };
    if (w) {
      addBlock(
        `Live Weather · ${w.label}`,
        `${Math.round(w.tempC)}°C (feels like ${Math.round(w.feelsC)}°C), ${w.condition}, humidity ${w.humidity}%.`,
        "Open-Meteo · Live"
      );
    }
    addBlock("Valorant Live Matches & Patch", val, "VLR.gg · Riot");
    addBlock("Active Free PC Game Drops", drops, "GamerPower");
  }

  function renderVaults() {
    const notesBox = $("notesVaultList");
    notesBox.innerHTML = state.notes.length
      ? state.notes
          .map(
            (n) =>
              `<div class="vault-row"><div><strong>${escapeHtml(n.title)}</strong>${n.dueLabel ? `<div class="vault-due">${escapeHtml(n.dueLabel)}</div>` : ""}</div><button class="dismiss-btn" data-del-note="${n.id}">✕</button></div>`
          )
          .join("")
      : `<p class="hint-text">No notes saved yet. Try: "Add a note, meeting on Monday."</p>`;

    notesBox.querySelectorAll("[data-del-note]").forEach((btn) => {
      btn.onclick = () => {
        state.notes = state.notes.filter((n) => n.id !== btn.dataset.delNote);
        saveState();
        renderVaults();
        updateGreeting();
      };
    });

    const memBox = $("memoryVaultList");
    memBox.innerHTML = state.memory.length
      ? state.memory
          .map(
            (m) =>
              `<div class="vault-row"><div><strong>${escapeHtml(m.key)}</strong>: ${escapeHtml(m.value)}</div><button class="dismiss-btn" data-del-mem="${m.id}">✕</button></div>`
          )
          .join("")
      : `<p class="hint-text">No personal memory saved yet. Try: "Remember that my favorite team is PRX."</p>`;

    memBox.querySelectorAll("[data-del-mem]").forEach((btn) => {
      btn.onclick = () => {
        state.memory = state.memory.filter((m) => m.id !== btn.dataset.delMem);
        saveState();
        renderVaults();
      };
    });
  }

  function escapeHtml(str) {
    return String(str).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  }

  // ---------- Living Neural Core Canvas Animation ----------
  function drawNeuralCore(canvas, t) {
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    const cx = w / 2;
    const cy = h / 2;
    const radius = Math.min(w, h) * 0.30;
    const theme = THEME_COLORS[state.settings.theme] || THEME_COLORS.cyberViolet;
    const primary = assistantState === "listening" ? "#22D3EE" : theme.primary;
    const secondary = assistantState === "listening" ? "#10B981" : theme.secondary;
    const energy =
      assistantState === "listening" ? Math.max(0.4, liveAmplitude) :
      assistantState === "thinking" ? 0.72 :
      assistantState === "speaking" ? 0.56 : 0.16;

    // 1. Aura
    const grad = ctx.createRadialGradient(cx, cy, radius * 0.2, cx, cy, radius * 1.85);
    grad.addColorStop(0, primary + "66");
    grad.addColorStop(0.55, secondary + "24");
    grad.addColorStop(1, "transparent");
    ctx.fillStyle = grad;
    ctx.beginPath();
    ctx.arc(cx, cy, radius * 1.85, 0, Math.PI * 2);
    ctx.fill();

    // 2. Listening 3-wave sonar
    if (assistantState === "listening") {
      for (let i = 0; i < 3; i++) {
        const phase = (t * 0.9 + i / 3) % 1;
        ctx.strokeStyle = `rgba(34, 211, 238, ${(1 - phase) * 0.75})`;
        ctx.lineWidth = 3;
        ctx.beginPath();
        ctx.arc(cx, cy, radius * (1.05 + phase * 0.85), 0, Math.PI * 2);
        ctx.stroke();
      }
    }

    // 3. Rotating telemetry arcs
    const speed = assistantState === "thinking" ? 2.4 : assistantState === "listening" ? 1.5 : 0.45;
    for (let i = 0; i < 4; i++) {
      const start = t * speed + (i * Math.PI) / 2;
      ctx.strokeStyle = i % 2 === 0 ? primary : secondary;
      ctx.globalAlpha = 0.75;
      ctx.lineWidth = Math.max(2, w * 0.008);
      ctx.lineCap = "round";
      ctx.beginPath();
      ctx.arc(cx, cy, radius * 1.38, start, start + Math.PI * 0.34);
      ctx.stroke();
    }
    ctx.globalAlpha = 1;

    // 4. 7 Plasma filaments
    const coreR = radius * (0.94 + Math.sin(t * 2.2) * 0.04 + energy * 0.14);
    for (let f = 0; f < 7; f++) {
      ctx.strokeStyle = f % 2 === 0 ? primary : secondary;
      ctx.globalAlpha = 0.28 + f * 0.05;
      ctx.lineWidth = Math.max(1.5, w * 0.0045);
      ctx.beginPath();
      for (let s = 0; s <= 40; s++) {
        const a = (s / 40) * Math.PI * 2;
        const wob = Math.sin(a * 3 + t * (1.8 + f * 0.25) + f * 0.9) * (coreR * (0.09 + energy * 0.1));
        const r = coreR * 0.84 + wob;
        const x = cx + Math.cos(a) * r;
        const y = cy + Math.sin(a) * r;
        if (s === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
      ctx.closePath();
      ctx.stroke();
    }
    ctx.globalAlpha = 1;

    // 5. Inner nucleus
    const nuc = ctx.createRadialGradient(cx - coreR * 0.14, cy - coreR * 0.16, 2, cx, cy, coreR * 0.72);
    nuc.addColorStop(0, "rgba(255,255,255,0.96)");
    nuc.addColorStop(0.52, primary);
    nuc.addColorStop(1, secondary + "44");
    ctx.fillStyle = nuc;
    ctx.beginPath();
    ctx.arc(cx, cy, coreR * 0.68, 0, Math.PI * 2);
    ctx.fill();
  }

  function startAnimationLoop() {
    const heroCanvas = $("heroCoreCanvas");
    const compactCanvas = $("compactCoreCanvas");
    const waveBars = $("waveBars");
    waveBars.innerHTML = "";
    const barEls = [];
    for (let i = 0; i < 11; i++) {
      const b = document.createElement("div");
      b.className = "wave-bar";
      waveBars.appendChild(b);
      barEls.push(b);
    }

    let last = 0;
    function frame(ts) {
      if (ts - last >= 33) {
        last = ts;
        const t = ts / 1000;
        if (!heroStage.classList.contains("hidden")) drawNeuralCore(heroCanvas, t);
        if (!chatStage.classList.contains("hidden")) drawNeuralCore(compactCanvas, t);
        if (assistantState === "listening") {
          liveAmplitude = Math.max(0.25, liveAmplitude * 0.93);
          barEls.forEach((b, idx) => {
            const w = Math.abs(Math.sin(t * 5.2 + idx * 0.55));
            const h = 8 + Math.min(1, liveAmplitude + w * 0.55) * 24;
            b.style.height = `${h}px`;
          });
        }
      }
      requestAnimationFrame(frame);
    }
    requestAnimationFrame(frame);
  }

  // ---------- Settings Sync & Modals ----------
  function openModal(id) { $(id).classList.remove("hidden"); }
  function closeModal(id) { $(id).classList.add("hidden"); }

  function populateGeminiModelSelect() {
    const sel = $("setGeminiModel");
    if (!sel) return;
    const current = (state.settings.geminiModel || DEFAULT_GEMINI_MODEL).trim() || DEFAULT_GEMINI_MODEL;
    const pool = Array.isArray(state.geminiModels) && state.geminiModels.length ? state.geminiModels : PRESET_GEMINI_MODELS;
    const seen = new Set();
    const choices = [current, ...pool, ...PRESET_GEMINI_MODELS].filter((m) => {
      const clean = String(m || "").trim();
      const k = clean.toLowerCase();
      if (!clean || seen.has(k)) return false;
      seen.add(k);
      return true;
    });
    sel.innerHTML = "";
    choices.forEach((m) => {
      const opt = document.createElement("option");
      opt.value = m;
      opt.textContent = m === DEFAULT_GEMINI_MODEL ? `${m} (Recommended · Auto-Latest)` : m;
      sel.appendChild(opt);
    });
    sel.value = current;
  }

  function populateVoiceSelect() {
    const sel = $("setElevenVoice");
    sel.innerHTML = "";
    (state.elevenVoices || DEFAULT_ELEVEN_VOICES).forEach((v) => {
      const opt = document.createElement("option");
      opt.value = v.id;
      opt.textContent = v.label;
      sel.appendChild(opt);
    });
    sel.value = state.settings.elevenVoiceId || DEFAULT_ELEVEN_VOICES[0].id;
  }

  function syncSettingsUI() {
    document.documentElement.setAttribute("data-theme", state.settings.theme || "cyberViolet");
    $("setNickname").value = state.settings.nickname;
    $("setUseLocation").checked = state.settings.useDeviceLocation !== false;
    $("setCity").value = state.settings.defaultCity;
    $("setTheme").value = state.settings.theme;
    $("setProvider").value = state.settings.provider;
    populateGeminiModelSelect();
    $("setGeminiKey").value = state.settings.geminiKey;
    const gmNote = $("geminiModelNote");
    if (gmNote && geminiModelLastDiag) {
      gmNote.textContent = geminiModelLastDiag;
      gmNote.style.color = geminiModelLastDiag.startsWith("✓") ? "#34d399" : "#f87171";
    }
    $("setOpenAiUrl").value = state.settings.openAiUrl;
    $("setOpenAiModel").value = state.settings.openAiModel;
    $("setOpenAiKey").value = state.settings.openAiKey;
    $("setAutoSpeak").checked = !!state.settings.autoSpeak;
    $("setWakeWord").checked = !!state.settings.wakeWord;
    $("setSpeechLocale").value = state.settings.speechLocale || "en-PH";
    $("setVoiceEngine").value = state.settings.voiceEngine;
    $("setElevenKey").value = state.settings.elevenKey;
    $("setSpotifyClientId").value = state.settings.spotifyClientId || "";
    const spConnected = !!(state.settings.spotifyClientId && state.settings.spotifyAccessToken);
    $("disconnectSpotifyBtn").classList.toggle("hidden", !spConnected);
    const testSpBtn = $("testSpotifyBtn");
    if (testSpBtn) testSpBtn.classList.toggle("hidden", !spConnected);
    const spNote = $("spotifyStatusNote");
    if (spotifyLastDiag) {
      setSpotifyDiagnostic(spotifyLastDiag);
    } else if (spNote) {
      spNote.style.color = spConnected ? "#34d399" : "";
      spNote.textContent = spConnected
        ? "✓ Spotify Connect active — FRIDAY auto-plays songs directly on your active Spotify device."
        : `Link your free Spotify Developer Client ID once (Redirect URI: ${spotifyRedirectUri()}) for true automatic track playback on iOS.`;
    }
    populateVoiceSelect();

    $("geminiFields").classList.toggle("hidden", state.settings.provider !== "gemini");
    $("openaiFields").classList.toggle("hidden", state.settings.provider !== "openai");
    $("elevenFields").classList.toggle("hidden", state.settings.voiceEngine !== "elevenlabs");
    renderVaults();
  }

  function bindSettingsEvents() {
    const update = (key, value) => {
      state.settings[key] = value;
      saveState();
      syncSettingsUI();
      renderQuickChips();
      updateGreeting();
    };
    $("setNickname").onchange = (e) => update("nickname", e.target.value.trim() || "boss");
    $("setUseLocation").onchange = (e) => {
      update("useDeviceLocation", e.target.checked);
      fetchWeatherAuto().then((w) => { liveWeather = w; updateTelemetryPill(); }).catch(() => {});
    };
    $("setCity").onchange = (e) => {
      update("defaultCity", e.target.value.trim() || "Bacolod City");
      fetchWeatherAuto().then((w) => { liveWeather = w; updateTelemetryPill(); }).catch(() => {});
    };
    $("setTheme").onchange = (e) => update("theme", e.target.value);
    $("setProvider").onchange = (e) => update("provider", e.target.value);
    $("setGeminiModel").onchange = (e) => update("geminiModel", e.target.value.trim() || DEFAULT_GEMINI_MODEL);
    $("setGeminiKey").onchange = (e) => {
      cachedLiveGeminiModels = [];
      update("geminiKey", e.target.value.trim());
    };
    const loadGmBtn = $("loadGeminiModelsBtn");
    if (loadGmBtn) {
      loadGmBtn.onclick = async () => {
        state.settings.geminiKey = $("setGeminiKey").value.trim();
        saveState();
        const note = $("geminiModelNote");
        if (!state.settings.geminiKey) {
          if (note) { note.style.color = "#f87171"; note.textContent = "Paste your Gemini API key first."; }
          return;
        }
        if (note) { note.style.color = ""; note.textContent = "Loading live Gemini models for your key…"; }
        try {
          const list = await fetchLiveGeminiModels();
          if (list.length) {
            if (!list.includes(state.settings.geminiModel)) {
              state.settings.geminiModel = list[0];
              saveState();
            }
            geminiModelLastDiag = `✓ Loaded ${list.length} live Gemini models · Active: ${state.settings.geminiModel}`;
            syncSettingsUI();
          } else if (note) {
            note.textContent = "No chat models returned for this key.";
          }
        } catch (err) {
          geminiModelLastDiag = `Model load failed: ${err.message}`;
          if (note) { note.style.color = "#f87171"; note.textContent = geminiModelLastDiag; }
        }
      };
    }
    $("setOpenAiUrl").onchange = (e) => update("openAiUrl", e.target.value.trim());
    $("setOpenAiModel").onchange = (e) => update("openAiModel", e.target.value.trim());
    $("setOpenAiKey").onchange = (e) => update("openAiKey", e.target.value.trim());
    $("setAutoSpeak").onchange = (e) => update("autoSpeak", e.target.checked);
    $("setWakeWord").onchange = (e) => {
      update("wakeWord", e.target.checked);
      if (e.target.checked) resumeWakeIfEnabled();
      else stopWakeListener();
      setStatus("idle");
    };
    $("setSpeechLocale").onchange = (e) => update("speechLocale", e.target.value);
    $("setVoiceEngine").onchange = (e) => update("voiceEngine", e.target.value);
    $("setElevenKey").onchange = (e) => update("elevenKey", e.target.value.trim());
    $("setElevenVoice").onchange = (e) => update("elevenVoiceId", e.target.value);
    $("setSpotifyClientId").onchange = (e) => update("spotifyClientId", e.target.value.trim());
    $("connectSpotifyBtn").onclick = () => {
      state.settings.spotifyClientId = $("setSpotifyClientId").value.trim();
      saveState();
      startSpotifyPkceLogin();
    };
    $("disconnectSpotifyBtn").onclick = () => {
      state.settings.spotifyAccessToken = "";
      state.settings.spotifyRefreshToken = "";
      state.settings.spotifyExpiresAt = 0;
      spotifyLastDiag = "";
      pendingSpotifyAutoplay = null;
      saveState();
      syncSettingsUI();
    };
    const testSpBtn = $("testSpotifyBtn");
    if (testSpBtn) {
      testSpBtn.onclick = () => {
        closeModal("settingsModal");
        submitPrompt("Play Isa Lang by Arthur Nery on Spotify");
      };
    }

    $("loadVoicesBtn").onclick = async () => {
      const key = state.settings.elevenKey.trim();
      const note = $("voiceNote");
      if (!key) { note.textContent = "Paste your ElevenLabs API key first."; return; }
      note.textContent = "Loading voices from ElevenLabs…";
      try {
        const r = await fetch("https://api.elevenlabs.io/v1/voices", { headers: { "xi-api-key": key } });
        if (!r.ok) throw new Error("HTTP " + r.status);
        const j = await r.json();
        const list = (j.voices || []).map((v) => ({
          id: v.voice_id,
          label: `${(v.name || "Voice").split(" - ")[0]} · ${(v.labels && v.labels.accent) || "Neural"}`,
        }));
        if (list.length) {
          state.elevenVoices = list;
          saveState();
          populateVoiceSelect();
          note.textContent = `Loaded ${list.length} voices from your ElevenLabs account.`;
        }
      } catch (err) {
        note.textContent = "Voice load failed: " + err.message;
      }
    };

    $("testVoiceBtn").onclick = () => {
      speakText(`All systems online, ${state.settings.nickname || "boss"}. FRIDAY iOS is ready whenever you need me.`);
    };
  }

  function syncComposerIcon() {
    const hasText = promptInput.value.trim().length > 0;
    micIcon.classList.toggle("hidden", hasText);
    sendIcon.classList.toggle("hidden", !hasText);
  }

  // ---------- Bootstrap ----------
  function init() {
    if ("serviceWorker" in navigator) {
      navigator.serviceWorker.register("./sw.js").catch(() => {});
    }

    const isIos = /iphone|ipad|ipod/i.test(navigator.userAgent);
    const isStandalone = window.navigator.standalone === true || window.matchMedia("(display-mode: standalone)").matches;
    if (isIos && !isStandalone && !state.installDismissed) {
      $("iosInstallBanner").classList.remove("hidden");
    }
    $("dismissInstallBtn").onclick = () => {
      state.installDismissed = true;
      saveState();
      $("iosInstallBanner").classList.add("hidden");
    };

    syncSettingsUI();
    handleSpotifyCallbackIfPresent();
    bindSettingsEvents();
    renderQuickChips();
    renderConversation();
    updateGreeting();
    setStatus("idle");
    startAnimationLoop();

    // Background weather warm-up (uses current location if permitted, else fallback city)
    fetchWeatherAuto()
      .then((w) => { liveWeather = w; updateTelemetryPill(); })
      .catch(() => {});

    // Wire primary interactions
    const onCoreTap = () => {
      if (assistantState === "speaking") stopSpeaking();
      else if (assistantState === "listening") finishActiveListening();
      else startActiveListening(true);
    };
    $("heroCoreTap").onclick = onCoreTap;
    $("compactCoreTap").onclick = onCoreTap;
    $("finishListenBtn").onclick = () => finishActiveListening();
    stopSpeakBtn.onclick = () => stopSpeaking();

    promptInput.addEventListener("input", syncComposerIcon);
    promptInput.addEventListener("keydown", (e) => {
      if (e.key === "Enter" && !e.shiftKey) {
        e.preventDefault();
        submitPrompt(promptInput.value);
      }
    });
    $("micOrSendBtn").onclick = () => {
      if (promptInput.value.trim()) submitPrompt(promptInput.value);
      else startActiveListening(true);
    };

    $("historyBtn").onclick = () => { renderSessionsModal(); openModal("historyModal"); };
    $("newChatBtn").onclick = () => {
      const ns = { id: "session_" + Date.now(), title: "New Conversation", updatedAt: Date.now(), count: 0 };
      state.sessions.unshift(ns);
      state.activeSessionId = ns.id;
      state.messagesBySession[ns.id] = [];
      saveState();
      renderConversation();
      closeModal("historyModal");
    };

    $("briefingBtn").onclick = () => { openModal("briefingModal"); refreshBriefing(); };
    $("refreshBriefingBtn").onclick = () => refreshBriefing();
    $("settingsBtn").onclick = () => { syncSettingsUI(); openModal("settingsModal"); };

    document.querySelectorAll("[data-close]").forEach((btn) => {
      btn.onclick = () => closeModal(btn.dataset.close);
    });
    document.querySelectorAll(".sheet-backdrop").forEach((bg) => {
      bg.onclick = (e) => { if (e.target === bg) bg.classList.add("hidden"); };
    });

    // When user wakes Spotify and returns to FRIDAY within 45s, auto-fire pending Connect playback
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible" && pendingSpotifyAutoplay && Date.now() - pendingSpotifyAutoplay.ts < 45000) {
        retryPendingSpotifyAutoplay(pendingSpotifyAutoplay, null);
      }
    });
  }

  document.addEventListener("DOMContentLoaded", init);
})();
