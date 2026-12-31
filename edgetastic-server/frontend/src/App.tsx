import logo from './logo.svg';
import { useEffect, useRef, useState } from 'react';
import { Activity, Cog, Moon, Sun, TrendingUp } from 'lucide-react';
import { uploadFile } from './api';
import EngineView from './views/EngineView';
import ReplayView from './views/ReplayView';
import TrendsView from './views/TrendsView';

type Theme = 'light' | 'dark';

function firstTheme(): Theme {
  const kept = localStorage.getItem('edgetastic-theme');
  if (kept === 'light' || kept === 'dark') return kept;
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

export default function App() {
  const [theme, setTheme] = useState<Theme>(firstTheme);
  const [page, setPage] = useState<'trends' | 'drive' | 'engine'>('trends');
  const [added, setAdded] = useState({ count: 0, tripId: '' });
  const [note, setNote] = useState<{ bad: boolean; text: string } | null>(null);
  const picker = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme);
    localStorage.setItem('edgetastic-theme', theme);
  }, [theme]);

  const add = async (files: FileList | null) => {
    let tripId = '';
    const lines: string[] = [];
    let bad = false;
    for (const file of Array.from(files || [])) {
      setNote({ bad: false, text: `Reading ${file.name}` });
      try {
        const trip = await uploadFile('/api/trips/upload', file);
        tripId = trip.trip_id;
        lines.push(`${file.name}: ${trip.already_there ? 'was here already' : `${trip.row_count} rows, ${trip.channels.length} readings`}`);
      } catch (why) {
        bad = true;
        lines.push(`${file.name}: ${(why as Error).message}`);
      }
    }
    if (picker.current) picker.current.value = '';
    if (lines.length) setNote({ bad, text: lines.join(' · ') });
    if (tripId) setAdded((a) => ({ count: a.count + 1, tripId }));
  };

  return (
    <div className="app-shell">
      <header className="topbar">
        <div className="topbar-inner">
          <div className="brand-row">
            <div className="brand">
              <img className="brand-logo" src={logo} alt="" width={40} height={40} />
              <div>
                <div className="brand-title">Edgetastic Server</div>
                <div className="brand-sub">Know before it breaks</div>
              </div>
            </div>
            <div className="topbar-actions">
              <span className="readonly-pill">On this computer only</span>
              <button
                className="icon-btn"
                onClick={() => setTheme((t) => (t === 'light' ? 'dark' : 'light'))}
                aria-label={`Switch to ${theme === 'light' ? 'dark' : 'light'} mode`}
              >
                {theme === 'light' ? <Moon size={16} /> : <Sun size={16} />}
              </button>
            </div>
          </div>
          <nav className="nav-tabs" aria-label="Pages">
            <button className={`nav-tab ${page === 'trends' ? 'active' : ''}`} onClick={() => setPage('trends')}><TrendingUp size={15} /> Drive after drive</button>
            <button className={`nav-tab ${page === 'drive' ? 'active' : ''}`} onClick={() => setPage('drive')}><Activity size={15} /> One drive</button>
            <button className={`nav-tab ${page === 'engine' ? 'active' : ''}`} onClick={() => setPage('engine')}><Cog size={15} /> Engine</button>
          </nav>
        </div>
      </header>
      <main className="main-content">
        <input ref={picker} type="file" accept=".csv,.zip,.gz" multiple hidden onChange={(e) => add(e.target.files)} />
        {note && <div className={`banner ${note.bad ? 'banner-red' : 'banner-green'}`} role="status" style={{ marginBottom: 12 }}>{note.text}</div>}
        {page === 'engine' && <EngineView added={added} onAdd={() => picker.current?.click()} />}
        {page === 'trends'
          && <TrendsView added={added} onAdd={() => picker.current?.click()} onOpen={(tripId) => { setAdded((a) => ({ count: a.count + 1, tripId })); setPage('drive'); }} />}
        {page === 'drive' && <ReplayView added={added} onAdd={() => picker.current?.click()} />}
      </main>
    </div>
  );
}
