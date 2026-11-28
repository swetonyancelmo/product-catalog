# Product Catalog — Estudos em Redis

API REST de catálogo de produtos criada para **estudar Redis como camada de cache** em uma aplicação Spring Boot. O PostgreSQL é a fonte da verdade e o Redis guarda temporariamente o resultado das buscas por ID.

## O que o projeto exercita

- Cache declarativo com a abstração do Spring (`@EnableCaching`, `@Cacheable`, `@CacheEvict`)
- Configuração do `RedisCacheManager`: TTL, serialização de chaves e valores
- Padrão **cache-aside**: consultar o cache primeiro e ir ao banco somente em caso de _cache miss_
- Invalidação de cache na atualização e na exclusão
- Limite de memória e política de descarte (`allkeys-lru`) no Redis
- Observação de _cache hit_ e _cache miss_ pelos logs

## Tecnologias

| Tecnologia | Versão |
| --- | --- |
| Java | 21 |
| Spring Boot (Web MVC, Data JPA, Data Redis, Validation) | 4.2.0 |
| PostgreSQL | 16 (Alpine) |
| Redis | 7 (Alpine) |
| Maven | build |
| Docker Compose | infraestrutura local |

## Como executar

### Pré-requisitos

- JDK 21 ou superior
- Maven
- Docker com Docker Compose

### Passo a passo

```bash
# 1. Suba o PostgreSQL e o Redis
docker compose up -d

# 2. Confira se os dois serviços estão "healthy"
docker compose ps

# 3. Inicie a aplicação
mvn spring-boot:run
```

A API fica disponível em `http://localhost:8080/api/v1/products`. As tabelas são criadas e atualizadas pelo Hibernate (`ddl-auto: update`).

Para encerrar:

```bash
docker compose down      # mantém os dados do PostgreSQL
docker compose down -v   # remove também o volume do banco
```

## Configuração

A aplicação lê as variáveis de ambiente abaixo (ver `src/main/resources/application.yml`):

| Variável | Padrão | Descrição |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | Porta da API |
| `DB_HOST` | `localhost` | Host do PostgreSQL |
| `DB_PORT` | `5432` | Porta do PostgreSQL |
| `DB_NAME` | `product_catalog` | Nome do banco |
| `DB_USER` | `postgres` | Usuário do banco |
| `DB_PASSWORD` | `postgres` | Senha do banco |
| `REDIS_HOST` | `localhost` | Host do Redis |
| `REDIS_PORT` | `6379` | Porta do Redis |

`DB_PORT` e `REDIS_PORT` também mudam as portas publicadas pelo Docker Compose. Já o nome do banco, o usuário e a senha do contêiner são fixos no `docker-compose.yml`: se alterar `DB_NAME`, `DB_USER` ou `DB_PASSWORD`, ajuste o arquivo também.

As credenciais padrão servem apenas para desenvolvimento local.

## Como o cache funciona

```
GET /api/v1/products/{id}
          │
          ▼
   Existe "products::{id}" no Redis?
          │
     ┌────┴─────┐
    sim        não
     │          │
     │          ▼
     │     Busca no PostgreSQL
     │          │
     │          ▼
     │     Grava no Redis (TTL de 60 s)
     │          │
     └────┬─────┘
          ▼
       Resposta
```

### Comportamento por operação

| Operação | Método do serviço | Efeito no cache |
| --- | --- | --- |
| Criar | `create` | Nenhum: o produto entra no cache na primeira busca por ID |
| Buscar por ID | `findById` | `@Cacheable`: lê do Redis ou grava após consultar o banco |
| Listar todos | `findAll` | Nenhum: sempre consulta o PostgreSQL |
| Atualizar | `update` | `@CacheEvict`: remove a chave do produto |
| Excluir | `delete` | `@CacheEvict`: remove a chave do produto |

### Configurações do cache

Definidas em `config/RedisConfig.java` e no `docker-compose.yml`:

| Item | Valor |
| --- | --- |
| Nome do cache | `products` |
| Formato da chave | `products::{id}` |
| Serialização da chave | `StringRedisSerializer` |
| Serialização do valor | JSON, com `JacksonJsonRedisSerializer<ProductResponse>` |
| TTL | 60 segundos |
| Valores nulos | Não são armazenados |
| Memória máxima do Redis | 128 MB |
| Política de descarte | `allkeys-lru` (remove as chaves usadas há mais tempo) |

> O serializador de valores é tipado para `ProductResponse` e vale como padrão para todos os caches. Para guardar outro tipo (uma lista, por exemplo), é preciso criar uma configuração específica para aquele cache.

## Experimentando o cache

Crie um produto:

```bash
curl -i -X POST http://localhost:8080/api/v1/products \
  -H "Content-Type: application/json" \
  -d '{"name":"Teclado Mecânico","description":"Switch marrom","price":349.90,"stockQuantity":10}'
```

Busque o mesmo produto duas vezes (troque `1` pelo ID retornado):

```bash
curl http://localhost:8080/api/v1/products/1
curl http://localhost:8080/api/v1/products/1
```

Na primeira chamada, o log da aplicação mostra a ida ao banco:

```
CACHE MISS! Buscando produto id=1 diretamente no PostgreSQL...
Consulta ao PostgreSQL para id=1 concluída em <tempo> ms
```

Na segunda, essas linhas não aparecem: o método nem é executado, pois a resposta vem do Redis.

### Inspecionando o Redis

Execute dentro de 60 segundos após a busca, antes de a chave expirar:

```bash
docker exec -it product-catalog-redis redis-cli
```

```
KEYS products::*        # lista as chaves do cache
GET products::1         # mostra o JSON armazenado
TTL products::1         # segundos restantes (-2 = chave não existe)
MONITOR                 # acompanha os comandos em tempo real (Ctrl+C para sair)
INFO stats              # inclui keyspace_hits e keyspace_misses
CONFIG GET maxmemory*   # confere o limite e a política de memória
```

`KEYS` e `MONITOR` são úteis para estudo local, mas devem ser evitados em produção por afetarem o desempenho. Para listar chaves em produção, use `SCAN`.

Depois, faça um `PUT` ou `DELETE` no produto e rode `TTL products::1` novamente: o retorno `-2` confirma a invalidação.

## Endpoints

Base: `/api/v1/products`

| Método | Rota | Descrição | Sucesso | Erros |
| --- | --- | --- | --- | --- |
| `POST` | `/` | Cria um produto | `201 Created` + header `Location` | `400` |
| `GET` | `/{id}` | Busca por ID (com cache) | `200 OK` | `404` |
| `GET` | `/` | Lista todos | `200 OK` | — |
| `PUT` | `/{id}` | Atualiza todos os campos | `200 OK` | `400`, `404` |
| `DELETE` | `/{id}` | Exclui um produto | `204 No Content` | `404` |

As rotas `/` correspondem a `/api/v1/products`, sem a barra no final.

```bash
# Listar
curl http://localhost:8080/api/v1/products

# Atualizar
curl -X PUT http://localhost:8080/api/v1/products/1 \
  -H "Content-Type: application/json" \
  -d '{"name":"Teclado Mecânico","description":"Switch vermelho","price":329.90,"stockQuantity":8}'

# Excluir
curl -i -X DELETE http://localhost:8080/api/v1/products/1
```

### Corpo da requisição (`POST` e `PUT`)

| Campo | Tipo | Regras |
| --- | --- | --- |
| `name` | string | Obrigatório, até 150 caracteres |
| `description` | string | Opcional, até 500 caracteres |
| `price` | decimal | Obrigatório, maior que zero |
| `stockQuantity` | inteiro | Obrigatório, zero ou maior |

A resposta traz esses campos e também `id`, `createdAt` e `updatedAt`.

### Formato de erro

Os erros tratados seguem o formato `ProblemDetail` (`application/problem+json`). Exemplo de falha de validação:

```json
{
  "title": "Dados de entrada inválidos",
  "status": 400,
  "detail": "Falha na validação dos campos",
  "instance": "/api/v1/products",
  "timestamp": "2026-01-01T12:00:00Z",
  "errors": {
    "price": "O preço deve ser maior que zero"
  }
}
```

## Estrutura do projeto

```
src/main/java/com/swetonyancelmo/product_catalog/
├── Startup.java        # Classe principal
├── config/             # Configuração do cache Redis
├── controller/         # Endpoints REST
├── dto/                # Entrada e saída da API
├── entity/             # Entidade JPA
├── exception/          # Tratamento global de erros
├── repository/         # Acesso ao PostgreSQL
└── service/            # Regras de negócio e anotações de cache
```

## Ideias para próximos estudos

- Cachear a listagem (`findAll`) e definir quando invalidá-la
- Usar `@CachePut` para atualizar o cache em vez de apenas removê-lo
- Definir TTLs diferentes para cada cache
- Tratar a indisponibilidade do Redis com um `CacheErrorHandler`, usando o banco como alternativa
- Invalidar o cache somente após o commit da transação (`transactionAware()`)
- Evitar _cache stampede_ com `@Cacheable(sync = true)`
- Medir a taxa de acerto do cache com Actuator e Micrometer
- Escrever testes de integração com Testcontainers
