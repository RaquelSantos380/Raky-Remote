import { createClient } from 'https://esm.sh/@supabase/supabase-js@2.121.0';
const supabase = createClient('https://wgtckgkblzkafifdyqng.supabase.co', 'sb_publishable_fmR6JrUZI-nZgmqx5v_Niw_5zXqYRRs', { auth: { autoRefreshToken: true, persistSession: true, detectSessionInUrl: true } });
const $ = id => document.getElementById(id);
const authPanel = $('auth-panel'), dashboard = $('dashboard'), authMessage = $('auth-message');
let mode = 'login';
function message(text, error = false) { authMessage.textContent = text; authMessage.classList.toggle('error', error); }
function setMode(next) {
  mode = next;
  $('auth-title').textContent = mode === 'signup' ? 'Criar sua conta' : 'Entrar na sua conta';
  $('auth-subtitle').textContent = mode === 'signup' ? 'Confirme seu e-mail para ativar o acesso.' : 'Use seu e-mail e sua senha.';
  $('auth-submit').textContent = mode === 'signup' ? 'Criar conta' : 'Entrar';
  $('password').autocomplete = mode === 'signup' ? 'new-password' : 'current-password';
  $('mode-toggle').textContent = mode === 'signup' ? 'Já tenho uma conta' : 'Criar uma conta';
  $('forgot').hidden = mode === 'signup'; message('');
}
$('mode-toggle').addEventListener('click', () => setMode(mode === 'login' ? 'signup' : 'login'));
$('auth-form').addEventListener('submit', async event => {
  event.preventDefault();
  const email = $('email').value.trim(), password = $('password').value;
  $('auth-submit').disabled = true;
  try {
    if (mode === 'signup') {
      const { data, error } = await supabase.auth.signUp({ email, password, options: { emailRedirectTo: location.origin + location.pathname } });
      if (error) throw error;
      message(data.session ? 'Conta criada e acesso liberado.' : 'Conta criada! Abra o link enviado ao seu e-mail para confirmar o cadastro.');
    } else {
      const { error } = await supabase.auth.signInWithPassword({ email, password });
      if (error) throw error;
      message('Login realizado.');
    }
  } catch (error) { message(error.message || 'Não foi possível concluir. Confira os dados.', true); }
  finally { $('auth-submit').disabled = false; }
});
$('forgot').addEventListener('click', async () => {
  const email = $('email').value.trim();
  if (!email) return message('Digite seu e-mail acima para receber o link de recuperação.', true);
  $('forgot').disabled = true;
  try {
    const { error } = await supabase.auth.resetPasswordForEmail(email, { redirectTo: location.origin + location.pathname });
    if (error) throw error;
    message('Se o e-mail estiver cadastrado, você receberá um link para redefinir a senha.');
  } catch (error) { message(error.message || 'Não foi possível enviar o link.', true); }
  finally { $('forgot').disabled = false; }
});
$('logout').addEventListener('click', async () => { const { error } = await supabase.auth.signOut(); if (error) message(error.message, true); });
async function loadDevices(user) {
  const list = $('device-list'); list.textContent = 'Carregando dispositivos...';
  const { data, error } = await supabase.from('remote_devices').select('id,device_name,status,created_at,last_seen_at').eq('user_id', user.id).order('created_at', { ascending: false });
  if (error) { list.textContent = 'Não foi possível carregar os dispositivos: ' + error.message; return; }
  list.replaceChildren();
  if (!data.length) { const p = document.createElement('p'); p.className = 'hint'; p.textContent = 'Nenhum dispositivo cadastrado ainda.'; list.append(p); return; }
  for (const device of data) {
    const item = document.createElement('article'); item.className = 'device-item';
    const info = document.createElement('div'), name = document.createElement('strong'), status = document.createElement('span');
    name.textContent = device.device_name; status.className = 'hint';
    status.textContent = 'Status: ' + ({ pending:'Aguardando pareamento', paired:'Pareado', offline:'Offline', revoked:'Acesso revogado' }[device.status] || device.status);
    info.append(name, status); item.append(info);
    if (device.status !== 'revoked') {
      const revoke = document.createElement('button'); revoke.type = 'button'; revoke.className = 'danger'; revoke.textContent = 'Revogar';
      revoke.addEventListener('click', async () => {
        revoke.disabled = true;
        const { error: e } = await supabase.from('remote_devices').update({ status:'revoked', updated_at:new Date().toISOString() }).eq('id', device.id).eq('user_id', user.id);
        if (e) { message('Não foi possível revogar: ' + e.message, true); revoke.disabled = false; } else await loadDevices(user);
      });
      item.append(revoke);
    }
    list.append(item);
  }
}
$('device-form').addEventListener('submit', async event => {
  event.preventDefault();
  const { data: { user } } = await supabase.auth.getUser(); if (!user) return;
  const button = $('device-form').querySelector('button'); button.disabled = true;
  const { error } = await supabase.from('remote_devices').insert({ user_id:user.id, device_name:$('device-name').value.trim() });
  if (error) message('Não foi possível adicionar: ' + error.message, true);
  else { $('device-name').value = 'Meu Android'; await loadDevices(user); }
  button.disabled = false;
});
async function renderSession(session) {
  const signedIn = !!session?.user;
  authPanel.hidden = signedIn; dashboard.hidden = !signedIn;
  $('auth-status').textContent = signedIn ? '● Conta conectada' : '● Não conectado';
  $('auth-status').className = 'status ' + (signedIn ? 'online' : 'offline');
  if (signedIn) { $('user-email').textContent = session.user.email || 'Conta autenticada'; await loadDevices(session.user); }
}
supabase.auth.onAuthStateChange((_event, session) => { queueMicrotask(() => renderSession(session)); });
const { data: { session } } = await supabase.auth.getSession();
await renderSession(session);
