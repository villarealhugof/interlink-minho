# Guia de Instalação e Execução Local

Este guia explica passo a passo como colocar o projeto completo (**Kafka + PostgreSQL + B1–B4 + COMP06 + Rejeitados + Interface Web Vue.js**) a funcionar em **Windows, macOS ou Linux**.

---

## 1. Pré-requisitos

### Para executar a aplicação completa (modo recomendado — Docker)
Apenas precisas de duas ferramentas instaladas:
1. **Git** — [git-scm.com](https://git-scm.com/)
2. **Docker Desktop** (Windows/macOS) ou **Docker Engine + Docker Compose v2** (Linux) — [docker.com](https://www.docker.com/products/docker-desktop/)

> **Nota importante:** **NÃO** precisas de ter Java, Maven nem Node.js instalados no teu PC para compilar e executar o projeto completo! O `Dockerfile` multi-stage trata automaticamente do build Vue (`node:22-alpine`), da compilação e testes Java (`maven:3.9.9-eclipse-temurin-21`) e da imagem final (`eclipse-temurin:21-jre`).

### Opcional (apenas se quiseres editar e correr testes fora do Docker)
- **JDK 21** e **Maven 3.9+** (para correr `mvn test` diretamente no terminal).
- **Node.js 22+** (apenas se quiseres editar ficheiros em `web/` com *hot-reload* `npm run dev`).

---

## 2. Obter ou atualizar o repositório

### Se ainda não tens o repositório no teu PC
```bash
git clone https://github.com/villarealhugof/interlink-minho.git
cd interlink-minho
```

### Se já tens o repositório clonado
Garante que estás na branch `main` e puxa a versão mais recente:
```bash
git checkout main
git pull origin main
```
*(Se tiveres alterações locais que não queres perder antes do pull, corre primeiro `git status` e faz `git stash` ou commit na tua branch.)*

---

## 3. Arrancar o projeto completo com Docker Compose

1. **Abre o Docker Desktop** e aguarda até o motor Docker indicar estado ativo (*Engine running*).
2. Na pasta raiz `interlink-minho`, executa:
   ```bash
   docker compose up -d --build
   ```
   - **Primeira vez:** demora cerca de 2 a 4 minutos (transfere as imagens base `node:22-alpine`, `maven:3.9.9-eclipse-temurin-21`, `eclipse-temurin:21-jre`, `postgres:17`, `apache/kafka:3.9.1`, compila o frontend Vue, corre `mvn verify` e constrói `interlink-pipeline:local`).
   - **Arranques seguintes (sem alterações de código):** basta `docker compose up -d` (~15 segundos).

3. **Confirmar que todos os serviços arrancaram:**
   ```bash
   docker compose ps
   ```
   Estado esperado:
   - **`Up` / `healthy`:** `kafka`, `postgres`, `b1`, `b2`, `b3`, `b4`, `persistencia`, `publicador-rejeitados`, `diagnostico-rejeitados`, `web`.
   - **`Exited (0)` (normal — executam uma vez no arranque):** `kafka-init`, `topicos`, `postgres-init`.

---

## 4. Aceder e testar a aplicação

### Interface Web de Demonstração
Abre no navegador:
- **URL:** `http://localhost:8080`

Validação rápida em 30 segundos:
1. No topo direito deve aparecer **`API disponível`**.
2. Em **Nova análise**, clica em **`Exemplo com transbordo`** (`186 → 16`) e depois em **`Analisar percurso`**.
3. O progresso deve evoluir até **`Concluída`** em poucos segundos → clica em **`Ver resultado`** para ver as alternativas (incluindo `14_1` direta e `14_1 + 96_5` via `CARMO (MERCADO)`).
4. Em **Gestão de dados**, consulta os alertas de qualidade, o estado das fontes (TUB/MAP/Trip Updates), comparações de versões e exportação PDF/CSV.
5. Em **Reavaliação**, clica em **`Executar todos`** para validar os 5 cenários offline de `2026-10-19` (`RT01`–`RT03`).
6. Em **Diagnóstico**, verifica **Análises guardadas** e testa **`Mensagem repetida (T03)`** e **`Prazo expirado (T05)`**.

### Outros pontos de acesso locais
| Serviço | Endereço / Credenciais |
|---|---|
| **Interface Web + API HTTP** | `http://localhost:8080` (`/api/estado`, `/api/paragens`, `/api/analises`, `/api/realtime`, `/api/diagnostico`) |
| **PostgreSQL 17** | `localhost:5432` · BD: `interlink` · Utilizador: `interlink` · Password: `interlink_dev` |
| **Apache Kafka 3.9.1** | `localhost:9092` (externo no host) / `kafka:29092` (interno entre contentores) |

### Submissão via CLI (`COMP01`)
Para executar o comando CLI oficial sobre `exemplos/186-16/MSG01.json`:
```bash
docker compose --profile cli run --rm pedido
```

---

## 5. Parar, reiniciar ou limpar dados entre testes

- **Parar os contentores mantendo os dados (PostgreSQL e Kafka):**
  ```bash
  docker compose down
  ```
- **Limpar TUDO (apagar volumes da BD e Kafka para começar uma demonstração do zero):**
  ```bash
  docker compose down -v
  docker compose up -d
  ```
- **Ver logs em tempo real de qualquer serviço:**
  ```bash
  docker compose logs -f web
  docker compose logs -f b1 b2 b3 b4 persistencia
  ```

---

## 6. Correr testes automatizados (opcional para desenvolvimento)

### Testes unitários e HTTP offline (sem precisar do Docker ligado)
Com JDK 21 + Maven instalados:
```bash
mvn test
```

### Testes de integração reais contra PostgreSQL 17 + Kafka 3.9.1 (infraestrutura isolada)
A base de dados principal (`interlink`) está protegida contra operações destrutivas. Para correr a suite completa numa infraestrutura isolada (`interlink_test`):
```bash
docker compose -f compose.test.yaml --profile runner run --rm testes
docker compose -f compose.test.yaml down -v
```

### Desenvolvimento live do frontend Vue.js (opcional)
Se quiseres mexer na interface em `web/` com atualização instantânea:
- **Com Node.js 22+ local:**
  ```bash
  cd web
  npm ci
  npm run dev
  ```
  Abre `http://localhost:5173` (o Vite faz proxy automático de `/api` e `/assets` para `http://localhost:8080`).
- **Compilar o bundle sem ter Node instalado no PC (via Docker):**
  ```bash
  docker run --rm -v "${PWD}:/workspace" -w /workspace/web node:22-alpine sh -c "npm ci && npm run build"
  ```
  Depois atualiza o contentor `web`:
  ```bash
  docker compose up -d --build --no-deps web
  ```

---

## 7. Resolução rápida de problemas comuns

| Problema | Causa provável | Como resolver |
|---|---|---|
| `error during connect` / `dockerDesktopLinuxEngine` | Docker Desktop não está aberto. | Abrir o Docker Desktop e aguardar que o ícone fique verde. |
| `port is already allocated` (`8080`, `5432` ou `9092`) | Outro serviço (ex.: PostgreSQL local ou outro servidor web) está a usar a porta. | Parar o serviço conflituoso no teu PC (no Windows: Serviços → PostgreSQL) ou libertar a porta `8080`. |
| Análise fica presa em `Pendente` | Um dos workers (`b1`–`b4` ou `persistencia`) parou ou ainda está a arrancar. | Correr `docker compose ps` e `docker compose logs -f b1 b2 b3 b4 persistencia`; se necessário, `docker compose restart b1 b2 b3 b4 persistencia`. |
| A interface mostra dados de testes antigos | Os volumes `postgres-data` e `kafka-data` persistem entre reinícios. | Correr `docker compose down -v` seguido de `docker compose up -d`. |
| Build Docker lento após alterar apenas ficheiros em `web/` | A etapa Maven revalida o projeto completo no `Dockerfile`. | É normal (~60–90 s com `mvn verify`). Para reconstruir só o serviço web sem reiniciar Kafka/BD: `docker compose up -d --build --no-deps web`. |
