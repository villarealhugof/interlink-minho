# InterLink Minho · Protótipo M3

Sistema de apoio à decisão para a análise de ligações intermunicipais de transporte público. O protótipo M3 está organizado em dois incrementos:

- **Incremento 1 (horários planeados):** implementa a Pipeline B (`MSG01`–`MSG05`) sobre oferta GTFS Schedule previamente preparada. O caso de referência das paragens `186 → 16` em `2026-06-15` (viagem direta `14_1` e ligação via paragem `275` com `14_1` e `96_5`) valida o comportamento dos filtros com dados da TUB.
- **Incremento 2 (GTFS Realtime — RF14 e RF15):** decisão posterior do grupo para antecipar a integração de dados operacionais e a reavaliação de transbordos através da reprodução local de uma captura real de `2026-10-19` (`TripUpdates`), sem mapa nem consulta a serviços externos. Os documentos originais do M2 e dos Desafios 1 a 5 permanecem inalterados.

A cobertura do corredor intermunicipal requer validação própria.

## Começar

1. Ler a [divisão de tarefas confirmada](tarefas.md), o [plano dos dois incrementos](docs/plano.md) e a ficha do respetivo componente no [documento M3](docs/referencias/InterLink_Minho_M3_Desafios_1_a_5.docx).
2. Com Python 3.8 ou superior, executar na raiz os comandos abaixo (em Windows pode usar-se `py -3` em vez de `python3`).
3. Cada pessoa começa pelo exemplo de entrada da sua etapa. O produtor e o consumidor de cada tópico comparam os campos antes de juntar as rotas.

```sh
python3 scripts/verificar_exemplo.py
python3 scripts/preparar_pedido.py
```

O primeiro comando verifica os exemplos extraídos dos anexos. O segundo escreve em stdout um pedido novo com IDs únicos e 60 segundos de validade. A data de serviço mantém-se para selecionar a mesma oferta histórica. Quando o produtor estiver implementado, deve gerar o pedido no momento do envio.

## Conteúdo

| Diretório | Utilização |
|---|---|
| docs/referencias | Relatório M2 para decisões e RNF, Excel 4SRS para responsabilidades, Word M3 para contratos e testes. |
| docs | Plano de trabalho, fluxo Git e guião de integração. |
| exemplos/186-16 | Cinco mensagens de referência. MSG02 a MSG05 servem de saídas esperadas e de entradas para desenvolver cada etapa isoladamente. |
| dados | Proveniência e preparação da oferta e dos critérios. |
| scripts | Verificação dos exemplos e geração local de pedidos. |
| src | Espaço para a implementação Camel. A aplicação, o broker e a persistência são tarefas do primeiro incremento. |

## Colocar no GitHub

O ZIP contém o repositório Git inicializado, com um primeiro commit em `main`. Extrair a pasta inteira. Um elemento cria um repositório **privado** vazio no espaço escolhido pelo grupo (os documentos académicos identificam os autores), sem gerar README ou licença. Dentro da pasta extraída, substituir URL_DO_REPOSITORIO pelo endereço fornecido pelo GitHub.

```sh
git status
git remote add origin URL_DO_REPOSITORIO
git push -u origin main
```

Adicionar os restantes quatro colegas em Settings → Collaborators ou pela equipa da organização. Cada colega aceita o convite e usa `git clone URL_DO_REPOSITORIO`. Para começar uma tarefa, atualizar main com `git pull --ff-only` e criar uma branch, por exemplo `git switch -c feat/b2-pesquisa`. Abrir um pull request para main, indicar a mensagem usada como entrada, o resultado observado e pedir revisão ao colega indicado no plano.

Os slides da UC ficam na plataforma da disciplina. Se o grupo disponibilizar o projeto editável Visual Paradigm, colocá-lo em docs/referencias com a versão correspondente ao M2.


## Amostra de teste COMP07/B1

**Proveniência da oferta (`dados/map/`):**
- **Fornecedor:** Transportes Urbanos de Braga (TUB), https://www.tub.pt.
- **Versão:** `TUB-2026-v1`.

**Verificação:** `scripts/verificar_gtfs.py` confirma os ficheiros e colunas usados por B1 e a presença das viagens `14_1` e `96_5` (evidência: `docs/evidencias/b1/01_verificar_gtfs.txt`).

**Serviços ativos em 2026-06-15 (segunda-feira):** `1, 7, 9, 10` (2068 viagens), calculados por `scripts/servicos_por_data.py` (evidência: `docs/evidencias/b1/02_servicos_2026-06-15.txt`).

**Amostra `dados/amostra.json`:** extrato direto de `dados/map/`, gerado por `scripts/preparar_amostra.py` (evidência: `docs/evidencias/b1/03_preparar_amostra.txt`). Não contém valores inventados. Inclui:
- `14_1` e `96_5`: serviço `1` (dias úteis), devem ser selecionadas em `2026-06-15`;
- `96_169`: serviço `2` (sábados), serviço inativo em `2026-06-15`, deve ser excluída.

**Nota sobre exceções:** os dados reais não têm exceções (`calendar_dates.txt`) em 2026; as 18 exceções do serviço `1` incluídas na amostra são de 2012 a 2019 e não afetam `2026-06-15`. Por isso, o caso "inativo ou excecionado" da tarefa é coberto por um serviço inativo real (`96_169`), sem criar exceções fictícias.