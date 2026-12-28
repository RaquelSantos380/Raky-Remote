# Raky Remote

Painel web privado para controlar **um dispositivo Android próprio**, mediante login e permissões explícitas no aparelho.

## O que já está implementado

- Login e cadastro com e-mail e senha via Supabase Auth.
- Confirmação de e-mail e solicitação de recuperação de senha.
- Área privada para cadastrar e revogar dispositivos.
- Banco de dados com RLS para separar dispositivos e sessões por usuário.
- Canal Supabase Realtime privado, com políticas de acesso baseadas no usuário autenticado.
- Painel web com sinalização WebRTC, vídeo ao vivo e canal de dados para comandos remotos.
- Mapeamento de toque que considera as barras pretas do vídeo, para os pontos tocados corresponderem à tela real.
- Gestos de toque e arraste, rolagem, voltar e início, com captura de ponteiro no navegador.
- Renovação automática da sessão Android durante uma captura ativa.

## Estado atual

- Painel web com login, gerenciamento de dispositivos e sinalização privada.
- Aplicativo Android com login/pareamento, autorização MediaProjection, captura WebRTC, renovação de sessão e comandos via AccessibilityService.
- A compilação e o teste ponta a ponta em aparelho físico são obrigatórios antes de considerar o controle remoto pronto.

## Arquitetura

1. **Web:** GitHub Pages, HTTPS, Supabase Auth e supabase-js.
2. **Sinalização:** canal Supabase Realtime privado por conta autenticada.
3. **Vídeo e dados:** WebRTC; o vídeo não deve ser enviado como imagens base64 pelo canal de sinalização.
4. **Android:** MediaProjection para captura com consentimento do sistema e AccessibilityService para ações de acessibilidade permitidas.

## Segurança

- Nenhuma chave service_role no navegador.
- A chave pública Supabase é destinada ao cliente e depende das políticas RLS para proteção dos dados.
- Tabelas remote_devices e remote_sessions protegidas por RLS.
- Canal privado limitado a mensagens do tópico vinculado ao ID do usuário autenticado.
- O app deverá exibir uma notificação persistente durante captura/controle e oferecer desconexão imediata.
- Não usar para monitorar ou controlar aparelhos sem consentimento.
- Jogos e aplicativos podem bloquear automação; não contornar proteções ou regras de terceiros.

## Configuração necessária no Supabase

No painel do projeto, em **Authentication → URL Configuration**:
- Site URL: https://raquelsantos380.github.io/Raky-Remote/
- Redirect URL permitida: https://raquelsantos380.github.io/Raky-Remote/**

Mantenha confirmação de e-mail ativada. O link de confirmação e recuperação precisa retornar ao domínio publicado.

## Hospedagem e limites

GitHub Pages hospeda somente os arquivos estáticos. Supabase Realtime transporta a sinalização; WebRTC transmite o vídeo diretamente entre os pares quando a rede permite. Redes com NAT/firewall restritivo podem precisar de um serviço TURN dedicado. O funcionamento contínuo e a compatibilidade com todo app/jogo não podem ser garantidos antes dos testes.

## Validação pendente

- Recompilar o APK após as últimas alterações de gestos e renovação de sessão.
- Instalar o APK atualizado, autorizar captura e acessibilidade e testar a chamada com o painel.
- Configurar TURN se a rede não permitir conexão direta.
