-- The expiry offerings a program can choose from. They are ways of counting time, not any
-- one company's data; a program names the one it uses in its configuration.

INSERT INTO expiry_policy (code, version, period_unit, period_amount, boundary, description) VALUES
    ('CALENDAR_12M_END_OF_DAY', 1, 'MONTHS', 12,  'END_OF_DAY',
     'Usable through the end of the calendar day 12 months after earning'),
    ('CALENDAR_12M_INSTANT',    1, 'MONTHS', 12,  'INSTANT',
     '12 calendar months after earning, at the same time of day'),
    ('DAYS_365',                1, 'DAYS',   365, 'INSTANT',
     'Exactly 365 days after earning');
