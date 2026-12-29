import { createClient } from '@supabase/supabase-js';

const supabaseUrl = import.meta.env.VITE_SUPABASE_URL;
const supabaseAnonKey = import.meta.env.VITE_SUPABASE_ANON_KEY;

// Без VITE_SUPABASE_* (например, CI-сборка без секретов) supabase-js бросает
// исключение прямо на createClient и кладёт весь рендерер — белое окно.
// Подставляем заглушку: лаунчер запускается всегда, онлайн-фичи (авторизация,
// скины, каталог) недоступны, пока не заданы настоящие значения.
export const supabaseConfigured = Boolean(supabaseUrl && supabaseAnonKey);

export const supabase = createClient(
  supabaseUrl || 'https://placeholder.supabase.co',
  supabaseAnonKey || 'public-anon-key',
  {
    auth: {
      persistSession: true,
      autoRefreshToken: true,
    },
  },
);
