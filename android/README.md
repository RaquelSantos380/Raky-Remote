# Aplicativo Android Raky Remote

## Nesta versão

- Login e pareamento com a mesma conta do painel.
- Autorização de captura pelo diálogo oficial do Android (MediaProjection).
- Serviço em primeiro plano com notificação persistente e ação **Parar**.
- Sinalização privada Supabase Realtime para oferta, resposta e candidatos ICE.
- WebRTC com transmissão de tela para o painel.
- DataChannel para comandos de toque, rolagem, voltar e início.
- Os toques dependem de ativar manualmente o serviço de acessibilidade nas configurações do Android.

## Instalação e primeiro uso

1. Instale o APK atualizado.
2. Entre com a mesma conta do site e confirme que o aparelho está pareado.
3. Toque em **Autorizar captura da tela** e confirme o diálogo do Android.
4. Toque em **Configurar acessibilidade** e ative Raky Remote se quiser usar toques e navegação.
5. No site, toque em **Conectar Android**.
6. No celular, leia a solicitação e toque em **Aceitar**.
7. A tela deverá aparecer no painel; use **Desconectar** no site ou **Parar** na notificação para encerrar.

## Limites importantes

- A compilação automática precisa terminar com sucesso e a conexão deve ser testada em aparelho real.
- O STUN pode não atravessar algumas redes; redes restritas podem exigir servidor TURN.
- O Android pode interromper captura quando o usuário revoga a permissão, fecha o serviço ou o sistema encerra o processo.
- Não use para controlar aparelhos sem consentimento. A captura só começa após autorização do Android e aceite da solicitação.
